package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationState;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.VerificationId;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AuthorizationAcceptanceTest {
    private static final String MERCHANT_ID = "mock-merchant";
    private static final PaymentCustomerId PAYMENT_CUSTOMER_ID = new PaymentCustomerId(
            UUID.fromString("11111111-1111-4111-8111-111111111111"));
    private static final PaymentMethodId PAYMENT_METHOD_ID = new PaymentMethodId(
            UUID.fromString("0195f8ab-1234-7000-8000-000000000003"));
    private static final AuthorizationId AUTHORIZATION_ID = new AuthorizationId(
            UUID.fromString("0195f8ab-1234-7000-8000-000000000001"));
    private static final MerchantAttemptId ATTEMPT_ID = new MerchantAttemptId(
            UUID.fromString("33333333-3333-4333-8333-333333333333"));
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final Money AMOUNT = new Money(1000, Money.Currency.JPY);

    @Test
    @DisplayName("確認消費時刻と与信受付時刻が一致しない結果や確定より後の受付を復元しない")
    void validatesAcceptanceTimeAndVerificationConsumption() {
        // Given
        Authorization authorized = authorized();
        Instant later = NOW.plusSeconds(1);
        MockVerification laterConsumed = verification().consume(PAYMENT_METHOD_ID, later);
        MockVerification acceptedVerification = verification().consume(PAYMENT_METHOD_ID, NOW);
        // When
        AuthorizationAcceptance accepted = new AuthorizationAcceptance(authorized, acceptedVerification, NOW);
        Throwable differentConsumption = Assertions.catchThrowable(
                () -> new AuthorizationAcceptance(authorized, laterConsumed, NOW));
        Throwable acceptanceAfterEffective = Assertions.catchThrowable(
                () -> new AuthorizationAcceptance(authorized, laterConsumed, later));
        // Then
        Assertions.assertThat(accepted.acceptedAt()).isEqualTo(accepted.consumedVerification().usedAt());
        Assertions.assertThat(differentConsumption).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(acceptanceAfterEffective).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("確定時刻と受付時刻が同じなら保留状態の受付結果を復元できない")
    void rejectsPendingAtImmediateResolution() {
        // Given
        Authorization immediatelyAuthorized = authorized();
        Authorization forgedPending = new Authorization(immediatelyAuthorized.id(), immediatelyAuthorized.paymentMethodId(),
                immediatelyAuthorized.merchantId(), immediatelyAuthorized.merchantAttemptId(), immediatelyAuthorized.amount(),
                AuthorizationState.PENDING, immediatelyAuthorized.decision(), null, 0, null, null);
        MockVerification consumed = verification().consume(PAYMENT_METHOD_ID, NOW);
        // When・Then
        Assertions.assertThatThrownBy(() -> new AuthorizationAcceptance(forgedPending, consumed, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Authorization authorized() {
        PaymentCustomer paymentCustomer = new PaymentCustomer(PAYMENT_CUSTOMER_ID, MERCHANT_ID,
                new MerchantCustomerReference(UUID.randomUUID()),
                List.of(PaymentMethod.register(PAYMENT_METHOD_ID, PAYMENT_CUSTOMER_ID, MockInstrumentCode.MOCK_VISA, NOW)));
        return Authorization.accept(AUTHORIZATION_ID, paymentCustomer, MERCHANT_ID, PAYMENT_METHOD_ID, ATTEMPT_ID,
                AMOUNT, verification(), AuthorizationDecision.authorized(NOW, Duration.ofSeconds(60)), NOW).authorization();
    }

    private static MockVerification verification() {
        return MockVerification.issue(new VerificationId(UUID.fromString("0195f8ab-1234-7000-8000-000000000004")),
                new OperationDigest("a".repeat(64)), "demo-key-version", PAYMENT_METHOD_ID, NOW);
    }
}
