package com.netakiryosuke.inventory.domain.valueobject;

import jakarta.validation.ConstraintViolationException;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReservationIdentifiersTest {
    @Test
    @DisplayName("予約・Checkout・注文識別子を別の型として保持し、各UUIDの欠損を拒否する")
    void validatesIdentifiers() {
        // Given
        UUID id = UUID.randomUUID();

        // When
        ReservationId reservationId = new ReservationId(id);
        CheckoutId checkoutId = new CheckoutId(id);
        OrderId orderId = new OrderId(id);

        // Then
        Assertions.assertThat(reservationId.value()).isEqualTo(id);
        Assertions.assertThat(checkoutId.value()).isEqualTo(id);
        Assertions.assertThat(orderId.value()).isEqualTo(id);
        Assertions.assertThatThrownBy(() -> new ReservationId(null)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new CheckoutId(null)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new OrderId(null)).isInstanceOf(ConstraintViolationException.class);
    }
}
