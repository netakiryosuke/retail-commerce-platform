package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.valueobject.PointReservationState;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PointReservationTest {
    private static final UUID MEMBER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID FIRST_ID = UUID.fromString("0195f8ab-1234-7000-8000-000000000001");
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");

    @Test
    @DisplayName("予約の保証額・終端原資・識別値を復元時に検証する")
    void validatesReservationRestoration() {
        // Given
        UUID existingId = UUID.fromString("22222222-2222-4222-8222-222222222222");
        UUID checkoutId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();

        // When・Then
        Assertions.assertThat(new PointReservation(existingId, MEMBER_ID, "🛍".repeat(128), checkoutId,
                attemptId, null, 10, 10, NOW, 1, PointReservationState.HELD, 0).id()).isEqualTo(existingId);
        Assertions.assertThatThrownBy(() -> new PointReservation(existingId, MEMBER_ID, "🛍".repeat(129),
                checkoutId, attemptId, null, 10, 10, NOW, 1, PointReservationState.HELD, 0))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new PointReservation(existingId, MEMBER_ID, "\0",
                checkoutId, attemptId, null, 10, 10, NOW, 1, PointReservationState.HELD, 0))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new PointReservation(existingId, MEMBER_ID, "key",
                checkoutId, attemptId, null, 10, 11, NOW, 1, PointReservationState.HELD, 0))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointReservation(existingId, MEMBER_ID, "key",
                checkoutId, attemptId, null, 10, 1, NOW, 1, PointReservationState.RELEASED, 0))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointReservation(FIRST_ID, MEMBER_ID, "key", checkoutId,
                attemptId, null, 80, 0, NOW, 1, PointReservationState.CONSUMED, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
