package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodState;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PaymentCustomerTest {
    private static final String MERCHANT_ID = "demo-merchant";
    private static final PaymentCustomerId PAYMENT_CUSTOMER_ID = new PaymentCustomerId(UUID.randomUUID());
    private static final PaymentMethodId PAYMENT_METHOD_ID = new PaymentMethodId(UUID.fromString("0195f8ab-1234-7000-8000-000000000003"));
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");

    @Test
    @DisplayName("固定模擬手段だけを登録し、表示の先頭ゼロを保持する")
    void registersFixtureWithoutRealCardData() {
        // Given
        PaymentCustomer paymentCustomer = paymentCustomer();
        // When
        PaymentCustomer registered = paymentCustomer.registerPaymentMethod(PAYMENT_METHOD_ID, MockInstrumentCode.MOCK_VISA, NOW);
        PaymentMethod paymentMethod = registered.lookupPaymentMethod(PAYMENT_METHOD_ID);
        // Then
        Assertions.assertThat(paymentMethod.paymentCustomerId()).isEqualTo(PAYMENT_CUSTOMER_ID);
        Assertions.assertThat(paymentMethod.brand()).isEqualTo("MOCK VISA");
        Assertions.assertThat(paymentMethod.lastFour()).isEqualTo("0001");
        Assertions.assertThat(paymentCustomer.paymentMethods()).isEmpty();
    }

    @Test
    @DisplayName("支払手段の任意取得と既存必須取得は同じ所属判定を使う")
    void findsPaymentMethodWithoutChangingRequiredLookup() {
        // Given
        PaymentCustomer registered = paymentCustomer()
                .registerPaymentMethod(PAYMENT_METHOD_ID, MockInstrumentCode.MOCK_VISA, NOW);
        PaymentMethodId missingId = new PaymentMethodId(UUID.randomUUID());
        // When
        Optional<PaymentMethod> observed = registered.findPaymentMethod(PAYMENT_METHOD_ID);
        Optional<PaymentMethod> missing = registered.findPaymentMethod(missingId);
        Throwable failure = Assertions.catchThrowable(() -> registered.lookupPaymentMethod(missingId));
        // Then
        Assertions.assertThat(observed).contains(registered.lookupPaymentMethod(PAYMENT_METHOD_ID));
        Assertions.assertThat(missing).isEmpty();
        Assertions.assertThat(failure).isExactlyInstanceOf(IllegalArgumentException.class).hasMessage("Payment method not found");
    }

    @Test
    @DisplayName("無効化後に新規オーソリへ使用できず、元の手段IDは履歴に残る")
    void deactivatesMethodWithoutRemovingReference() {
        // Given
        PaymentCustomer registered = paymentCustomer().registerPaymentMethod(PAYMENT_METHOD_ID, MockInstrumentCode.MOCK_VISA, NOW);
        // When
        PaymentCustomer deactivated = registered.deactivatePaymentMethod(PAYMENT_METHOD_ID);
        // Then
        Assertions.assertThat(deactivated.lookupPaymentMethod(PAYMENT_METHOD_ID).state()).isEqualTo(PaymentMethodState.INACTIVE);
        Assertions.assertThat(deactivated.deactivatePaymentMethod(PAYMENT_METHOD_ID)).isSameAs(deactivated);
        Assertions.assertThatThrownBy(() -> deactivated.requireActivePaymentMethod(MERCHANT_ID, PAYMENT_METHOD_ID))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("別商店または別顧客の支払手段を使用できない")
    void rejectsForeignOwnership() {
        // Given
        PaymentCustomer registered = paymentCustomer().registerPaymentMethod(PAYMENT_METHOD_ID, MockInstrumentCode.MOCK_VISA, NOW);
        PaymentMethod foreign = PaymentMethod.register(PAYMENT_METHOD_ID, new PaymentCustomerId(UUID.randomUUID()),
                MockInstrumentCode.MOCK_VISA, NOW);
        // When
        Throwable merchantFailure = Assertions.catchThrowable(
                () -> registered.requireActivePaymentMethod("another-merchant", PAYMENT_METHOD_ID));
        Throwable customerFailure = Assertions.catchThrowable(() -> new PaymentCustomer(PAYMENT_CUSTOMER_ID, MERCHANT_ID,
                registered.merchantCustomerReference(), List.of(foreign)));
        // Then
        Assertions.assertThat(merchantFailure).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(customerFailure).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("商店識別子を平坦化してもUnicode上限と非空制約を直接生成で維持する")
    void validatesMerchantIdentifier() {
        // Given
        MerchantCustomerReference merchantReference = new MerchantCustomerReference(UUID.randomUUID());
        String maximumMerchantId = "🛍".repeat(128);
        // When
        PaymentCustomer valid = new PaymentCustomer(PAYMENT_CUSTOMER_ID, maximumMerchantId, merchantReference, List.of());
        Throwable missingMerchant = Assertions.catchThrowable(
                () -> new PaymentCustomer(PAYMENT_CUSTOMER_ID, null, merchantReference, List.of()));
        Throwable blankMerchant = Assertions.catchThrowable(
                () -> new PaymentCustomer(PAYMENT_CUSTOMER_ID, " ", merchantReference, List.of()));
        Throwable tooLongMerchant = Assertions.catchThrowable(
                () -> new PaymentCustomer(PAYMENT_CUSTOMER_ID, maximumMerchantId + "x", merchantReference, List.of()));
        Throwable malformedMerchant = Assertions.catchThrowable(
                () -> new PaymentCustomer(PAYMENT_CUSTOMER_ID, "merchant\0", merchantReference, List.of()));
        // Then
        Assertions.assertThat(valid.merchantId()).isEqualTo(maximumMerchantId);
        Assertions.assertThat(missingMerchant).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(blankMerchant).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(tooLongMerchant).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(malformedMerchant).isInstanceOf(IllegalArgumentException.class);
    }

    private static PaymentCustomer paymentCustomer() {
        return new PaymentCustomer(PAYMENT_CUSTOMER_ID, MERCHANT_ID, new MerchantCustomerReference(UUID.randomUUID()), List.of());
    }
}
