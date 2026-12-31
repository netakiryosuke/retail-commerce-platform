package com.netakiryosuke.mockpsp.application.service;

import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.entity.MockVerification;
import com.netakiryosuke.mockpsp.domain.entity.PaymentCustomer;
import com.netakiryosuke.mockpsp.domain.entity.PaymentMethod;
import com.netakiryosuke.mockpsp.domain.repository.AuthorizationRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationState;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.VerificationId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

class AuthorizationApplicationServiceTest {
    private static final String MERCHANT_ID = "fixture-merchant";
    private static final PaymentCustomerId CUSTOMER_ID = new PaymentCustomerId(
            UUID.fromString("11111111-1111-4111-8111-111111111111"));
    private static final PaymentMethodId METHOD_ID = new PaymentMethodId(
            UUID.fromString("0195f8ab-1234-7000-8000-000000000003"));
    private static final AuthorizationId AUTHORIZATION_ID = new AuthorizationId(
            UUID.fromString("0195f8ab-1234-7000-8000-000000000001"));
    private static final MerchantAttemptId ATTEMPT_ID = new MerchantAttemptId(
            UUID.fromString("33333333-3333-4333-8333-333333333333"));
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant EFFECTIVE = NOW.plusSeconds(10);
    private static final Duration VALIDITY = Duration.ofSeconds(60);
    private final AuthorizationRepository authorizationRepository = Mockito.mock(AuthorizationRepository.class);

    @Test
    @DisplayName("確定時刻前の照会はPENDINGのまま保持し保存しない")
    void pendingLookupDoesNotUpdate() {
        // Given
        Authorization pending = authorization(AuthorizationDecision.authorized(EFFECTIVE, VALIDITY));
        Mockito.when(authorizationRepository.findForUpdateByMerchantIdAndId(MERCHANT_ID, AUTHORIZATION_ID))
                .thenReturn(Optional.of(pending));
        AuthorizationApplicationService service = serviceAt(EFFECTIVE.minusNanos(1));

        // When
        Authorization result = service.lookup(MERCHANT_ID, AUTHORIZATION_ID);

        // Then
        Assertions.assertThat(result).isSameAs(pending);
        Assertions.assertThat(result.state()).isEqualTo(AuthorizationState.PENDING);
        Mockito.verify(authorizationRepository).findForUpdateByMerchantIdAndId(MERCHANT_ID, AUTHORIZATION_ID);
        Mockito.verifyNoMoreInteractions(authorizationRepository);
    }

    @Test
    @DisplayName("確定時刻の照会はロックした正本から与信を確定し受理時固定の期限を維持する")
    void dueLookupPersistsDomainTransition() {
        // Given
        Authorization pending = authorization(AuthorizationDecision.authorized(EFFECTIVE, VALIDITY));
        Authorization expected = pending.resolve(EFFECTIVE);
        Mockito.when(authorizationRepository.findForUpdateByMerchantIdAndId(MERCHANT_ID, AUTHORIZATION_ID))
                .thenReturn(Optional.of(pending));
        Mockito.when(authorizationRepository.save(expected)).thenReturn(expected);

        // When
        Authorization result = serviceAt(EFFECTIVE.plusNanos(999)).lookup(MERCHANT_ID, AUTHORIZATION_ID);

        // Then
        Assertions.assertThat(result).isEqualTo(expected);
        Assertions.assertThat(result.state()).isEqualTo(AuthorizationState.AUTHORIZED);
        Assertions.assertThat(result.expiresAt()).isEqualTo(EFFECTIVE.plus(VALIDITY));
        InOrder order = Mockito.inOrder(authorizationRepository);
        order.verify(authorizationRepository).findForUpdateByMerchantIdAndId(MERCHANT_ID, AUTHORIZATION_ID);
        order.verify(authorizationRepository).save(expected);
        order.verifyNoMoreInteractions();
    }

    @Test
    @DisplayName("試行検索は候補取得後に同商店の正本をロックし、古い候補ではなく現在の状態を返す")
    void searchUsesLockedCurrentState() {
        // Given
        Authorization pending = authorization(AuthorizationDecision.authorized(EFFECTIVE, VALIDITY));
        Authorization authorized = pending.resolve(EFFECTIVE);
        Mockito.when(authorizationRepository.findByMerchantIdAndMerchantAttemptId(MERCHANT_ID, ATTEMPT_ID))
                .thenReturn(Optional.of(pending));
        Mockito.when(authorizationRepository.findForUpdateByMerchantIdAndId(MERCHANT_ID, AUTHORIZATION_ID))
                .thenReturn(Optional.of(authorized));

        // When
        List<Authorization> results = serviceAt(EFFECTIVE.plusSeconds(1)).search(MERCHANT_ID, ATTEMPT_ID);

        // Then
        Assertions.assertThat(results).containsExactly(authorized);
        InOrder order = Mockito.inOrder(authorizationRepository);
        order.verify(authorizationRepository).findByMerchantIdAndMerchantAttemptId(MERCHANT_ID, ATTEMPT_ID);
        order.verify(authorizationRepository).findForUpdateByMerchantIdAndId(MERCHANT_ID, AUTHORIZATION_ID);
        order.verifyNoMoreInteractions();
    }

    @Test
    @DisplayName("未観測の試行検索は空集合を返し他商店に照会しない")
    void unobservedAttemptReturnsEmpty() {
        // Given
        Mockito.when(authorizationRepository.findByMerchantIdAndMerchantAttemptId("other-merchant", ATTEMPT_ID))
                .thenReturn(Optional.empty());

        // When
        List<Authorization> results = serviceAt(NOW).search("other-merchant", ATTEMPT_ID);

        // Then
        Assertions.assertThat(results).isEmpty();
        Mockito.verify(authorizationRepository).findByMerchantIdAndMerchantAttemptId("other-merchant", ATTEMPT_ID);
        Mockito.verifyNoMoreInteractions(authorizationRepository);
    }

    @Test
    @DisplayName("他商店からのID照会は固定の不存在例外を返す")
    void otherMerchantCannotLookupAuthorization() {
        // Given
        Mockito.when(authorizationRepository.findForUpdateByMerchantIdAndId("other-merchant", AUTHORIZATION_ID))
                .thenReturn(Optional.empty());

        // When・Then
        Assertions.assertThatThrownBy(() -> serviceAt(NOW).lookup("other-merchant", AUTHORIZATION_ID))
                .isInstanceOf(AuthorizationNotFoundException.class).hasMessage("Authorization not found");
        Mockito.verify(authorizationRepository).findForUpdateByMerchantIdAndId("other-merchant", AUTHORIZATION_ID);
        Mockito.verifyNoMoreInteractions(authorizationRepository);
    }

    @Test
    @DisplayName("期限到来時に遅延与信が未解決でも固定期限を延長せずEXPIREDを保存する")
    void expiresDelayedAuthorizationAtOriginalBoundary() {
        // Given
        Authorization pending = authorization(AuthorizationDecision.authorized(EFFECTIVE, VALIDITY));
        Instant expiresAt = EFFECTIVE.plus(VALIDITY);
        Authorization expired = pending.resolve(expiresAt);
        Mockito.when(authorizationRepository.findForUpdateByMerchantIdAndId(MERCHANT_ID, AUTHORIZATION_ID))
                .thenReturn(Optional.of(pending));
        Mockito.when(authorizationRepository.save(expired)).thenReturn(expired);

        // When
        Authorization result = serviceAt(expiresAt).lookup(MERCHANT_ID, AUTHORIZATION_ID);

        // Then
        Assertions.assertThat(result.state()).isEqualTo(AuthorizationState.EXPIRED);
        Assertions.assertThat(result.expiresAt()).isEqualTo(expiresAt);
        Mockito.verify(authorizationRepository).save(expired);
    }

    @Test
    @DisplayName("予定拒否は到来時に確定し、与信期限を作成しない")
    void persistsPlannedDecline() {
        // Given
        Authorization pending = authorization(new AuthorizationDecision(
                AuthorizationOutcome.DECLINED, EFFECTIVE, null, FailureCode.DECLINED));
        Authorization declined = pending.resolve(EFFECTIVE);
        Mockito.when(authorizationRepository.findForUpdateByMerchantIdAndId(MERCHANT_ID, AUTHORIZATION_ID))
                .thenReturn(Optional.of(pending));
        Mockito.when(authorizationRepository.save(declined)).thenReturn(declined);

        // When
        Authorization result = serviceAt(EFFECTIVE).lookup(MERCHANT_ID, AUTHORIZATION_ID);

        // Then
        Assertions.assertThat(result.state()).isEqualTo(AuthorizationState.DECLINED);
        Assertions.assertThat(result.expiresAt()).isNull();
        Mockito.verify(authorizationRepository).save(declined);
    }

    @Test
    @DisplayName("Repositoryが異なる商店の値を返した場合は状態を保存せず内部整合性障害とする")
    void rejectsMismatchedStoredScope() {
        // Given
        Authorization pending = authorization(AuthorizationDecision.authorized(EFFECTIVE, VALIDITY));
        Mockito.when(authorizationRepository.findForUpdateByMerchantIdAndId("other-merchant", AUTHORIZATION_ID))
                .thenReturn(Optional.of(pending));

        // When・Then
        Assertions.assertThatThrownBy(() -> serviceAt(EFFECTIVE).lookup("other-merchant", AUTHORIZATION_ID))
                .isInstanceOf(IllegalStateException.class).hasMessage("Stored authorization scope mismatch");
        Mockito.verify(authorizationRepository).findForUpdateByMerchantIdAndId("other-merchant", AUTHORIZATION_ID);
        Mockito.verifyNoMoreInteractions(authorizationRepository);
    }

    private AuthorizationApplicationService serviceAt(Instant instant) {
        return new AuthorizationApplicationService(authorizationRepository, Clock.fixed(instant, ZoneOffset.UTC));
    }

    private static Authorization authorization(AuthorizationDecision decision) {
        PaymentCustomer customer = new PaymentCustomer(CUSTOMER_ID, MERCHANT_ID,
                new MerchantCustomerReference(UUID.randomUUID()),
                List.of(PaymentMethod.register(METHOD_ID, CUSTOMER_ID, MockInstrumentCode.MOCK_VISA, NOW)));
        MockVerification verification = MockVerification.issue(new VerificationId(
                UUID.fromString("0195f8ab-1234-7000-8000-000000000004")), new OperationDigest("a".repeat(64)),
                "fixture-key-version", METHOD_ID, NOW);
        return Authorization.accept(AUTHORIZATION_ID, customer, MERCHANT_ID, METHOD_ID, ATTEMPT_ID,
                new Money(1000, Money.Currency.JPY), verification, decision, NOW).authorization();
    }
}
