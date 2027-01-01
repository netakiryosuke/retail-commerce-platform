package com.netakiryosuke.mockpsp.configuration;

import com.netakiryosuke.mockpsp.application.service.AuthorizationApplicationService;
import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.repository.AuthorizationRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationState;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.SimpleTransactionStatus;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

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
        reset(repository, transactionManager);
        when(transactionManager.getTransaction(any(TransactionDefinition.class)))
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
        when(repository.findByMerchantIdAndMerchantAttemptId(MERCHANT, attemptId)).thenReturn(Optional.empty());
        // When
        List<Authorization> result = service.search(attemptId);
        // Then
        assertThat(result).isEmpty();
        verify(repository).findByMerchantIdAndMerchantAttemptId(MERCHANT, attemptId);
        verify(transactionManager).getTransaction(org.mockito.ArgumentMatchers.argThat(TransactionDefinition::isReadOnly));
    }

    @Test
    @DisplayName("lookupは認証済み商店だけを照会し対象がなければ非公開")
    void lookupMerchant() {
        // Given
        authenticate("psp.authorization.read");
        AuthorizationId id = new AuthorizationId(UUID.fromString("00000000-0000-7000-8000-000000000001"));
        when(repository.findByMerchantIdAndId(MERCHANT, id)).thenReturn(Optional.empty());
        // When / Then
        assertThatThrownBy(() -> service.lookup(id)).hasMessage("Authorization not found");
        verify(repository).findByMerchantIdAndId(MERCHANT, id);
    }

    @Test
    @DisplayName("未認証または別操作scopeではRepositoryもTXも呼ばない")
    void deniedBeforeTransaction() {
        // Given
        MerchantAttemptId attemptId = new MerchantAttemptId(UUID.fromString("00000000-0000-7000-8000-000000000002"));
        // When / Then
        assertThatThrownBy(() -> service.search(attemptId))
                .isInstanceOf(org.springframework.security.core.AuthenticationException.class);
        authenticate("psp.capture.read");
        assertThatThrownBy(() -> service.search(attemptId))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        // Then
        verifyNoInteractions(repository, transactionManager);
    }

    @Test
    @DisplayName("PSP以外の認証型は正しいscopeでもTX開始前に拒否する")
    void rejectsWrongAuthenticationType() {
        // Given
        Jwt token = Jwt.withTokenValue("fixture-token").header("alg", "RS256").subject("fixture-sub").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token,
                List.of(new SimpleGrantedAuthority("SCOPE_psp.authorization.read"))));
        Authorization authorization = pending(MERCHANT, NOW, NOW.plusSeconds(60));
        // When / Then
        assertThatThrownBy(() -> service.search(authorization.merchantAttemptId()))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThatThrownBy(() -> service.lookup(authorization.id()))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verifyNoInteractions(repository, transactionManager);
    }

    @Test
    @DisplayName("検索は確定時刻ちょうどで確定済みDomainを返し元の状態を書き換えない")
    void searchResolvesAtEffectiveTime() {
        // Given
        authenticate("psp.authorization.read");
        Authorization pending = pending(MERCHANT, NOW, NOW.plusSeconds(60));
        when(repository.findByMerchantIdAndMerchantAttemptId(MERCHANT, pending.merchantAttemptId()))
                .thenReturn(Optional.of(pending));
        // When
        List<Authorization> result = service.search(pending.merchantAttemptId());
        // Then
        assertThat(result).containsExactly(pending.resolve(NOW));
        assertThat(result.getFirst().state()).isEqualTo(AuthorizationState.AUTHORIZED);
        assertThat(pending.state()).isEqualTo(AuthorizationState.PENDING);
        verify(repository).findByMerchantIdAndMerchantAttemptId(MERCHANT, pending.merchantAttemptId());
        org.mockito.Mockito.verifyNoMoreInteractions(repository);
        verify(transactionManager).getTransaction(org.mockito.ArgumentMatchers.argThat(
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
        when(repository.findByMerchantIdAndId(MERCHANT, future.id()))
                .thenReturn(Optional.of(future), Optional.of(expired));
        // When
        Authorization pending = service.lookup(future.id());
        Authorization resolved = service.lookup(expired.id());
        // Then
        assertThat(pending).isEqualTo(future);
        assertThat(resolved).isEqualTo(expired.resolve(NOW));
        assertThat(resolved.state()).isEqualTo(AuthorizationState.EXPIRED);
        verify(repository, org.mockito.Mockito.times(2)).findByMerchantIdAndId(MERCHANT, future.id());
        org.mockito.Mockito.verifyNoMoreInteractions(repository);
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
        when(repository.findByMerchantIdAndMerchantAttemptId(MERCHANT, own.merchantAttemptId()))
                .thenReturn(Optional.of(otherMerchant));
        when(repository.findByMerchantIdAndMerchantAttemptId(MERCHANT, otherAttempt)).thenReturn(Optional.of(own));
        when(repository.findByMerchantIdAndId(MERCHANT, own.id())).thenReturn(Optional.of(otherMerchant));
        when(repository.findByMerchantIdAndId(MERCHANT, otherId)).thenReturn(Optional.of(own));
        // When / Then
        assertThatThrownBy(() -> service.search(own.merchantAttemptId())).hasMessage("Stored authorization scope mismatch");
        assertThatThrownBy(() -> service.search(otherAttempt)).hasMessage("Stored authorization scope mismatch");
        assertThatThrownBy(() -> service.lookup(own.id())).hasMessage("Stored authorization scope mismatch");
        assertThatThrownBy(() -> service.lookup(otherId)).hasMessage("Stored authorization scope mismatch");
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
            return mock(AuthorizationRepository.class);
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return mock(PlatformTransactionManager.class);
        }

        @Bean
        AuthorizationApplicationService service(AuthorizationRepository repository) {
            return new AuthorizationApplicationService(repository, Clock.fixed(NOW, ZoneOffset.UTC));
        }
    }
}
