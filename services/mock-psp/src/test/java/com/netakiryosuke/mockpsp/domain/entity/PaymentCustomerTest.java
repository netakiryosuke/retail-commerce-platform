package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantId;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodState;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PaymentCustomerTest {
    private static final MerchantId MERCHANT_ID = new MerchantId("demo-merchant");
    private static final PaymentCustomerId CUSTOMER_ID = new PaymentCustomerId(UUID.randomUUID());
    private static final PaymentMethodId METHOD_ID = new PaymentMethodId(UUID.fromString("0195f8ab-1234-7000-8000-000000000003"));
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");

    @Test
    @DisplayName("固定模擬手段だけを登録し、表示の先頭ゼロを保持する")
    void registersFixtureWithoutRealCardData() {
        // Given
        PaymentCustomer customer = customer();
        // When
        PaymentCustomer registered = customer.registerMethod(METHOD_ID, MockInstrumentCode.MOCK_VISA, NOW);
        PaymentMethod method = registered.lookupMethod(METHOD_ID);
        // Then
        Assertions.assertThat(method.customerId()).isEqualTo(CUSTOMER_ID);
        Assertions.assertThat(method.brand()).isEqualTo("MOCK VISA");
        Assertions.assertThat(method.lastFour()).isEqualTo("0001");
        Assertions.assertThat(customer.methods()).isEmpty();
    }

    @Test
    @DisplayName("無効化後に新規オーソリへ使用できず、元の手段IDは履歴に残る")
    void deactivatesMethodWithoutRemovingReference() {
        // Given
        PaymentCustomer registered = customer().registerMethod(METHOD_ID, MockInstrumentCode.MOCK_VISA, NOW);
        // When
        PaymentCustomer deactivated = registered.deactivateMethod(METHOD_ID);
        // Then
        Assertions.assertThat(deactivated.lookupMethod(METHOD_ID).state()).isEqualTo(PaymentMethodState.INACTIVE);
        Assertions.assertThat(deactivated.deactivateMethod(METHOD_ID)).isSameAs(deactivated);
        Assertions.assertThatThrownBy(() -> deactivated.requireActiveMethod(MERCHANT_ID, METHOD_ID))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("別商店または別顧客の支払手段を使用できない")
    void rejectsForeignOwnership() {
        // Given
        PaymentCustomer registered = customer().registerMethod(METHOD_ID, MockInstrumentCode.MOCK_VISA, NOW);
        PaymentMethod foreign = PaymentMethod.register(METHOD_ID, new PaymentCustomerId(UUID.randomUUID()),
                MockInstrumentCode.MOCK_VISA, NOW);
        // When
        Throwable merchantFailure = Assertions.catchThrowable(
                () -> registered.requireActiveMethod(new MerchantId("another-merchant"), METHOD_ID));
        Throwable customerFailure = Assertions.catchThrowable(() -> new PaymentCustomer(CUSTOMER_ID, MERCHANT_ID,
                registered.merchantCustomerReference(), List.of(foreign)));
        // Then
        Assertions.assertThat(merchantFailure).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(customerFailure).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("DB復元時もfixture以外のブランド・末尾を許容しない")
    void rejectsNonFixtureDisplay() {
        // Given
        MockInstrumentCode fixture = MockInstrumentCode.MOCK_VISA;
        // When
        Throwable brandFailure = Assertions.catchThrowable(() -> new PaymentMethod(METHOD_ID, CUSTOMER_ID, fixture,
                PaymentMethodState.ACTIVE, "OTHER MOCK", "0001", NOW));
        Throwable lastFourFailure = Assertions.catchThrowable(() -> new PaymentMethod(METHOD_ID, CUSTOMER_ID, fixture,
                PaymentMethodState.ACTIVE, "MOCK VISA", "9999", NOW));
        // Then
        Assertions.assertThat(brandFailure).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(lastFourFailure).isInstanceOf(IllegalArgumentException.class);
    }

    private static PaymentCustomer customer() {
        return new PaymentCustomer(CUSTOMER_ID, MERCHANT_ID, new MerchantCustomerReference(UUID.randomUUID()), List.of());
    }
}
