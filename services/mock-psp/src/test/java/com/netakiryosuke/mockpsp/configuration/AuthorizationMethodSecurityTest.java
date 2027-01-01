package com.netakiryosuke.mockpsp.configuration;

import com.netakiryosuke.mockpsp.application.service.AuthorizationApplicationService;
import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.repository.AuthorizationRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationState;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.SimpleTransactionStatus;

@SpringJUnitConfig(AuthorizationMethodSecurityTest.TestConfiguration.class)
class AuthorizationMethodSecurityTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final String ISSUER = "https://example.invalid/realms/m2m";
    private static final String MERCHANT = "fixture-merchant";

    @Autowired
    private AuthorizationApplicationService service;

    @Autowired
    private AuthorizationRepository repository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void prepare() {
        Mockito.reset(repository, transactionManager);
        Mockito.when(transactionManager.getTransaction(ArgumentMatchers.any(TransactionDefinition.class)))
                .thenReturn(new SimpleTransactionStatus());
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("検索は認証済み商店だけを照会し結果未観測なら空一覧")
    void searchMerchant() {
        // Given
        authenticate("psp.authorization.read");
        MerchantAttemptId attemptId = new MerchantAttemptId(UUID.fromString("00000000-0000-7000-8000-000000000002"));
        Mockito.when(repository.findByMerchantIdAndMerchantAttemptId(MERCHANT, attemptId)).thenReturn(Optional.empty());
        // When
        List<Authorization> result = service.search(attemptId);
        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verify(repository).findByMerchantIdAndMerchantAttemptId(MERCHANT, attemptId);
        Mockito.verify(transactionManager).getTransaction(ArgumentMatchers.argThat(TransactionDefinition::isReadOnly));
    }

    @Test
    @DisplayName("lookupは認証済み商店だけを照会し対象がなければ非公開")
    void lookupMerchant() {
        // Given
        authenticate("psp.authorization.read");
        AuthorizationId id = new AuthorizationId(UUID.fromString("00000000-0000-7000-8000-000000000001"));
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, id)).thenReturn(Optional.empty());
        // When
        Throwable failure = Assertions.catchThrowable(() -> service.lookup(id));
        // Then
        Assertions.assertThat(failure).hasMessage("Authorization not found");
        Mockito.verify(repository).findByMerchantIdAndId(MERCHANT, id);
    }

    @Test
    @DisplayName("未認証または別操作scopeではRepositoryもTXも呼ばない")
    void deniedBeforeTransaction() {
        // Given
        MerchantAttemptId attemptId = new MerchantAttemptId(UUID.fromString("00000000-0000-7000-8000-000000000002"));
        // When
        Throwable unauthenticated = Assertions.catchThrowable(() -> service.search(attemptId));
        authenticate("psp.capture.read");
        Throwable wrongScope = Assertions.catchThrowable(() -> service.search(attemptId));
        // Then
        Assertions.assertThat(unauthenticated).isInstanceOf(AuthenticationException.class);
        Assertions.assertThat(wrongScope).isInstanceOf(AccessDeniedException.class);
        Mockito.verifyNoInteractions(repository, transactionManager);
    }

    @Test
    @DisplayName("PSP以外の認証型は正しいscopeでもTX開始前に拒否する")
    void rejectsWrongAuthenticationType() {
        // Given
        Jwt token = Jwt.withTokenValue("fixture-token").header("alg", "RS256").subject("fixture-sub").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token,
                List.of(new SimpleGrantedAuthority("SCOPE_psp.authorization.read"))));
        Authorization authorization = pending(MERCHANT, NOW, NOW.plusSeconds(60));
        // When
        Throwable searchFailure = Assertions.catchThrowable(() -> service.search(authorization.merchantAttemptId()));
        Throwable lookupFailure = Assertions.catchThrowable(() -> service.lookup(authorization.id()));
        // Then
        Assertions.assertThat(searchFailure).isInstanceOf(AccessDeniedException.class);
        Assertions.assertThat(lookupFailure).isInstanceOf(AccessDeniedException.class);
        Mockito.verifyNoInteractions(repository, transactionManager);
    }

    @Test
    @DisplayName("検索は確定時刻ちょうどで確定済みDomainを返し元の状態を書き換えない")
    void searchResolvesAtEffectiveTime() {
        // Given
        authenticate("psp.authorization.read");
        Authorization pending = pending(MERCHANT, NOW, NOW.plusSeconds(60));
        Mockito.when(repository.findByMerchantIdAndMerchantAttemptId(MERCHANT, pending.merchantAttemptId()))
                .thenReturn(Optional.of(pending));
        // When
        List<Authorization> result = service.search(pending.merchantAttemptId());
        // Then
        Assertions.assertThat(result).containsExactly(pending.resolve(NOW));
        Assertions.assertThat(result.getFirst().state()).isEqualTo(AuthorizationState.AUTHORIZED);
        Assertions.assertThat(pending.state()).isEqualTo(AuthorizationState.PENDING);
        Mockito.verify(repository).findByMerchantIdAndMerchantAttemptId(MERCHANT, pending.merchantAttemptId());
        Mockito.verifyNoMoreInteractions(repository);
        Mockito.verify(transactionManager).getTransaction(ArgumentMatchers.argThat(
                definition -> definition.isReadOnly()
                        && definition.getIsolationLevel() == TransactionDefinition.ISOLATION_REPEATABLE_READ));
    }

    @Test
    @DisplayName("lookupは未確定結果と期限ちょうどの失効をそれぞれDomainで返す")
    void lookupResolvesExpiryBoundary() {
        // Given
        authenticate("psp.authorization.read");
        Authorization future = pending(MERCHANT, NOW.plusSeconds(1), NOW.plusSeconds(61));
        Authorization expired = pending(MERCHANT, NOW.minusSeconds(60), NOW);
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, future.id()))
                .thenReturn(Optional.of(future), Optional.of(expired));
        // When
        Authorization pending = service.lookup(future.id());
        Authorization resolved = service.lookup(expired.id());
        // Then
        Assertions.assertThat(pending).isEqualTo(future);
        Assertions.assertThat(resolved).isEqualTo(expired.resolve(NOW));
        Assertions.assertThat(resolved.state()).isEqualTo(AuthorizationState.EXPIRED);
        Mockito.verify(repository, Mockito.times(2)).findByMerchantIdAndId(MERCHANT, future.id());
        Mockito.verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("Repositoryが違う商店・試行ID・オーソリIDを返しても非公開")
    void rejectsMismatchedRepositoryResults() {
        // Given
        authenticate("psp.authorization.read");
        Authorization otherMerchant = pending("other-merchant", NOW, NOW.plusSeconds(60));
        Authorization own = pending(MERCHANT, NOW, NOW.plusSeconds(60));
        MerchantAttemptId otherAttempt = new MerchantAttemptId(UUID.fromString("00000000-0000-7000-8000-000000000009"));
        AuthorizationId otherId = new AuthorizationId(UUID.fromString("00000000-0000-7000-8000-000000000008"));
        Mockito.when(repository.findByMerchantIdAndMerchantAttemptId(MERCHANT, own.merchantAttemptId()))
                .thenReturn(Optional.of(otherMerchant));
        Mockito.when(repository.findByMerchantIdAndMerchantAttemptId(MERCHANT, otherAttempt)).thenReturn(Optional.of(own));
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, own.id())).thenReturn(Optional.of(otherMerchant));
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, otherId)).thenReturn(Optional.of(own));
        // When
        Throwable searchMerchantFailure = Assertions.catchThrowable(() -> service.search(own.merchantAttemptId()));
        Throwable searchAttemptFailure = Assertions.catchThrowable(() -> service.search(otherAttempt));
        Throwable lookupMerchantFailure = Assertions.catchThrowable(() -> service.lookup(own.id()));
        Throwable lookupIdFailure = Assertions.catchThrowable(() -> service.lookup(otherId));
        // Then
        Assertions.assertThat(searchMerchantFailure).hasMessage("Stored authorization scope mismatch");
        Assertions.assertThat(searchAttemptFailure).hasMessage("Stored authorization scope mismatch");
        Assertions.assertThat(lookupMerchantFailure).hasMessage("Stored authorization scope mismatch");
        Assertions.assertThat(lookupIdFailure).hasMessage("Stored authorization scope mismatch");
    }

    private static Authorization pending(String merchant, Instant effectiveAt, Instant expiresAt) {
        return new Authorization(new AuthorizationId(UUID.fromString("00000000-0000-7000-8000-000000000001")),
                new PaymentMethodId(UUID.fromString("00000000-0000-7000-8000-000000000003")),
                merchant, new MerchantAttemptId(UUID.fromString("00000000-0000-7000-8000-000000000002")),
                new Money(100, Money.Currency.JPY), AuthorizationState.PENDING,
                AuthorizationDecision.authorized(effectiveAt, Duration.between(effectiveAt, expiresAt)),
                null, 0, null, null);
    }

    private static void authenticate(String scope) {
        PspTokenPolicy policy = new PspTokenPolicy(new PspSecurityProperties(true, ISSUER,
                ISSUER + "/protocol/openid-connect/certs", "fixture-sub", MERCHANT), Clock.fixed(NOW, ZoneOffset.UTC));
        Jwt token = Jwt.withTokenValue("fixture-token").header("alg", "RS256")
                .issuer(ISSUER).subject("fixture-sub").audience(List.of("psp-api"))
                .claim("azp", "ec-psp").claim("typ", "Bearer").claim("scope", scope)
                .issuedAt(NOW.minusSeconds(1)).expiresAt(NOW.plusSeconds(299)).build();
        SecurityContextHolder.getContext().setAuthentication(policy.authenticate(token));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableMethodSecurity
    @EnableTransactionManagement
    static class TestConfiguration {
        @Bean
        AuthorizationRepository repository() {
            return Mockito.mock(AuthorizationRepository.class);
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return Mockito.mock(PlatformTransactionManager.class);
        }

        @Bean
        AuthorizationApplicationService service(AuthorizationRepository repository) {
            return new AuthorizationApplicationService(repository, Clock.fixed(NOW, ZoneOffset.UTC));
        }
    }
}
