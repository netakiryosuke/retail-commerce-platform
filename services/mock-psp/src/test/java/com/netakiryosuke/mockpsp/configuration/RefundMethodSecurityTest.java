package com.netakiryosuke.mockpsp.configuration;

import com.netakiryosuke.mockpsp.application.exception.RefundNotFoundException;
import com.netakiryosuke.mockpsp.application.service.RefundApplicationService;
import com.netakiryosuke.mockpsp.domain.repository.RefundRepository;
import com.netakiryosuke.mockpsp.domain.entity.Refund;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantRefundReference;
import com.netakiryosuke.mockpsp.domain.valueobject.RefundId;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationState;
import java.time.Clock;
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

@SpringJUnitConfig(RefundMethodSecurityTest.TestConfiguration.class)
class RefundMethodSecurityTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final String ISSUER = "https://example.invalid/realms/m2m";
    private static final String MERCHANT = "fixture-merchant";

    @Autowired
    private RefundApplicationService service;

    @Autowired
    private RefundRepository repository;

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

    private static final RefundId ID = new RefundId(UUID.fromString("00000000-0000-7000-8000-000000000001"));
    private static final CaptureId CAPTURE = new CaptureId(UUID.fromString("00000000-0000-7000-8000-000000000002"));
    private static final MerchantRefundReference REFERENCE = new MerchantRefundReference(
            UUID.fromString("00000000-0000-7000-8000-000000000003"));

    @Test
    @DisplayName("返金検索は商店と参照の完全一致で未観測なら空一覧")
    void searchUnobserved() {
        // Given
        authenticate("psp.refund.read");
        Mockito.when(repository.findByMerchantIdAndMerchantRefundReference(MERCHANT, REFERENCE))
                .thenReturn(Optional.empty());
        // When
        List<Refund> result = service.search(REFERENCE);
        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verify(repository).findByMerchantIdAndMerchantRefundReference(MERCHANT, REFERENCE);
        Mockito.verifyNoMoreInteractions(repository);
        Mockito.verify(transactionManager).getTransaction(ArgumentMatchers.argThat(definition -> definition.isReadOnly()
                && definition.getIsolationLevel() == TransactionDefinition.ISOLATION_REPEATABLE_READ));
    }

    @Test
    @DisplayName("返金照会は結果未観測と別商店を識別できない")
    void lookupUnobserved() {
        // Given
        authenticate("psp.refund.read");
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, ID)).thenReturn(Optional.empty());
        // When
        Throwable failure = Assertions.catchThrowable(() -> service.lookup(ID));
        // Then
        Assertions.assertThat(failure).isExactlyInstanceOf(RefundNotFoundException.class).hasMessage("Refund not found");
        Mockito.verify(repository).findByMerchantIdAndId(MERCHANT, ID);
        Mockito.verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("予定時刻境界に保存済みの成功・失敗を評価し再検索でも変更しない")
    void resolveFixedOutcome() {
        // Given
        authenticate("psp.refund.read");
        Refund pending = refund(MERCHANT, ID, REFERENCE, NOW.plusNanos(1000), OperationOutcome.SUCCEEDED, null);
        Refund succeeded = refund(MERCHANT, ID, REFERENCE, NOW, OperationOutcome.SUCCEEDED, null);
        Refund failed = refund(MERCHANT, ID, REFERENCE, NOW, OperationOutcome.FAILED, FailureCode.OPERATION_FAILED);
        Mockito.when(repository.findByMerchantIdAndMerchantRefundReference(MERCHANT, REFERENCE))
                .thenReturn(Optional.of(pending), Optional.of(succeeded));
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, ID)).thenReturn(Optional.of(failed));
        // When
        Refund before = service.search(REFERENCE).getFirst();
        Refund at = service.search(REFERENCE).getFirst();
        Refund rejected = service.lookup(ID);
        // Then
        Assertions.assertThat(before.state()).isEqualTo(OperationState.PENDING);
        Assertions.assertThat(before.completedAt()).isNull();
        Assertions.assertThat(before.failureCode()).isNull();
        Assertions.assertThat(at.state()).isEqualTo(OperationState.SUCCEEDED);
        Assertions.assertThat(at.completedAt()).isEqualTo(NOW);
        Assertions.assertThat(rejected.state()).isEqualTo(OperationState.FAILED);
        Assertions.assertThat(rejected.failureCode()).isEqualTo(FailureCode.OPERATION_FAILED);
        Assertions.assertThat(succeeded.state()).isEqualTo(OperationState.PENDING);
        Assertions.assertThat(failed.state()).isEqualTo(OperationState.PENDING);
        Mockito.verify(repository, Mockito.times(2)).findByMerchantIdAndMerchantRefundReference(MERCHANT, REFERENCE);
        Mockito.verify(repository).findByMerchantIdAndId(MERCHANT, ID);
        Mockito.verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("返金検索・照会はRepositoryの不正な商店とID・参照結果を拒否する")
    void rejectRepositoryMismatch() {
        // Given
        authenticate("psp.refund.read");
        RefundId otherId = new RefundId(UUID.fromString("00000000-0000-7000-8000-000000000004"));
        MerchantRefundReference otherReference = new MerchantRefundReference(
                UUID.fromString("00000000-0000-7000-8000-000000000005"));
        Refund foreign = refund("other-merchant", ID, REFERENCE, NOW, OperationOutcome.SUCCEEDED, null);
        Refund wrongId = refund(MERCHANT, otherId, REFERENCE, NOW, OperationOutcome.SUCCEEDED, null);
        Refund wrongReference = refund(MERCHANT, ID, otherReference, NOW, OperationOutcome.SUCCEEDED, null);
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, ID))
                .thenReturn(Optional.of(foreign), Optional.of(wrongId));
        Mockito.when(repository.findByMerchantIdAndMerchantRefundReference(MERCHANT, REFERENCE))
                .thenReturn(Optional.of(foreign), Optional.of(wrongReference));
        // When
        Throwable lookupForeign = Assertions.catchThrowable(() -> service.lookup(ID));
        Throwable lookupWrongId = Assertions.catchThrowable(() -> service.lookup(ID));
        Throwable searchForeign = Assertions.catchThrowable(() -> service.search(REFERENCE));
        Throwable searchWrongReference = Assertions.catchThrowable(() -> service.search(REFERENCE));
        // Then
        for (Throwable failure : List.of(lookupForeign, lookupWrongId, searchForeign, searchWrongReference)) {
            Assertions.assertThat(failure).isExactlyInstanceOf(IllegalStateException.class)
                    .hasMessage("Stored refund scope mismatch");
        }
    }

    @Test
    @DisplayName("未認証・別操作scope・別認証型を両操作ともTX前に拒否する")
    void deniesBeforeTransaction() {
        // Given
        // When
        Throwable unauthenticatedSearch = Assertions.catchThrowable(() -> service.search(REFERENCE));
        Throwable unauthenticatedLookup = Assertions.catchThrowable(() -> service.lookup(ID));
        authenticate("psp.refund");
        Throwable writeScopeSearch = Assertions.catchThrowable(() -> service.search(REFERENCE));
        Throwable writeScopeLookup = Assertions.catchThrowable(() -> service.lookup(ID));
        authenticate("psp.capture.read");
        Throwable differentScopeSearch = Assertions.catchThrowable(() -> service.search(REFERENCE));
        Throwable differentScopeLookup = Assertions.catchThrowable(() -> service.lookup(ID));
        Jwt token = Jwt.withTokenValue("fixture-token").header("alg", "RS256").subject("fixture-sub").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token,
                List.of(new SimpleGrantedAuthority("SCOPE_psp.refund.read"))));
        Throwable wrongTypeSearch = Assertions.catchThrowable(() -> service.search(REFERENCE));
        Throwable wrongTypeLookup = Assertions.catchThrowable(() -> service.lookup(ID));
        // Then
        Assertions.assertThat(unauthenticatedSearch).isInstanceOf(AuthenticationException.class);
        Assertions.assertThat(unauthenticatedLookup).isInstanceOf(AuthenticationException.class);
        for (Throwable failure : List.of(writeScopeSearch, writeScopeLookup, differentScopeSearch,
                differentScopeLookup, wrongTypeSearch, wrongTypeLookup)) {
            Assertions.assertThat(failure).isInstanceOf(AccessDeniedException.class);
        }
        Mockito.verifyNoInteractions(repository, transactionManager);
    }

    private static Refund refund(String merchant, RefundId id, MerchantRefundReference reference,
            Instant effectiveAt, OperationOutcome outcome, FailureCode failureCode) {
        return new Refund(id, CAPTURE, merchant, reference, new Money(100, Money.Currency.JPY),
                OperationState.PENDING, new OperationDecision(outcome, effectiveAt, failureCode));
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
        RefundRepository repository() {
            return Mockito.mock(RefundRepository.class);
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return Mockito.mock(PlatformTransactionManager.class);
        }

        @Bean
        RefundApplicationService service(RefundRepository repository) {
            return new RefundApplicationService(repository, Clock.fixed(NOW, ZoneOffset.UTC));
        }
    }
}
