package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodState;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PaymentMethodTest {
    private static final PaymentCustomerId PAYMENT_CUSTOMER_ID = new PaymentCustomerId(UUID.randomUUID());
    private static final PaymentMethodId PAYMENT_METHOD_ID = new PaymentMethodId(
            UUID.fromString("0195f8ab-1234-7000-8000-000000000003"));
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");

    @Test
    @DisplayName("DB復元時もfixture以外のブランド・末尾を許容しない")
    void rejectsNonFixtureDisplay() {
        // Given
        MockInstrumentCode fixture = MockInstrumentCode.MOCK_VISA;
        // When
        Throwable brandFailure = Assertions.catchThrowable(() -> new PaymentMethod(PAYMENT_METHOD_ID, PAYMENT_CUSTOMER_ID, fixture,
                PaymentMethodState.ACTIVE, "OTHER MOCK", "0001", NOW));
        Throwable lastFourFailure = Assertions.catchThrowable(() -> new PaymentMethod(PAYMENT_METHOD_ID, PAYMENT_CUSTOMER_ID, fixture,
                PaymentMethodState.ACTIVE, "MOCK VISA", "9999", NOW));
        // Then
        Assertions.assertThat(brandFailure).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(lastFourFailure).isInstanceOf(IllegalArgumentException.class);
    }

}
