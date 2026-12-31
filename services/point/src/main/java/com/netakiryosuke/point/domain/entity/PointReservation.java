package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.infrastructure.DomainDependencyProbe;
import com.netakiryosuke.point.domain.validation.CodePointLength;
import com.netakiryosuke.point.domain.validation.DomainValidator;
import com.netakiryosuke.point.domain.shared.PointAmounts;
import com.netakiryosuke.point.domain.valueobject.PointReservationState;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.util.UUID;

public record PointReservation(
        @NotNull
        UUID id,
        @NotNull
        UUID memberId,
        @NotNull
        @CodePointLength(max = 128)
        String reservationKey,
        @NotNull
        UUID checkoutId,
        @NotNull
        UUID attemptId,
        UUID orderId,
        @Positive
        @Max(PointAmounts.MAX)
        long amount,
        @PositiveOrZero
        @Max(PointAmounts.MAX)
        long protectedPrincipal,
        @NotNull
        Instant reservedAt,
        @Positive
        @Max(PointAmounts.MAX)
        long epoch,
        @NotNull
        PointReservationState state,
        @PositiveOrZero
        @Max(PointAmounts.MAX)
        long version) {

    public PointReservation(UUID id, UUID memberId, String reservationKey, UUID checkoutId, UUID attemptId,
            UUID orderId, long amount, long protectedPrincipal, Instant reservedAt, long epoch,
            PointReservationState state, long version) {
        this.id = id;
        this.memberId = memberId;
        this.reservationKey = DomainDependencyProbe.preserveReservationKey(reservationKey);
        this.checkoutId = checkoutId;
        this.attemptId = attemptId;
        this.orderId = orderId;
        this.amount = amount;
        this.protectedPrincipal = protectedPrincipal;
        this.reservedAt = reservedAt;
        this.epoch = epoch;
        this.state = state;
        this.version = version;
        DomainValidator.validate(this);
        if (protectedPrincipal > amount || (state != PointReservationState.HELD && protectedPrincipal != 0)
                || (state == PointReservationState.CONSUMED && orderId == null)) {
            throw new IllegalArgumentException("Invalid reservation principal");
        }
    }

    PointReservation reducePrincipal(long amount) {
        requireHeld();
        if (amount <= 0 || amount > protectedPrincipal) {
            throw new IllegalArgumentException("Invalid principal reduction");
        }
        return new PointReservation(id, memberId, reservationKey, checkoutId, attemptId, orderId, this.amount,
                protectedPrincipal - amount, reservedAt, epoch, state, Math.incrementExact(version));
    }

    PointReservation bindOrder(UUID expectedOrderId) {
        if (expectedOrderId == null) {
            throw new IllegalArgumentException("Missing order identifier");
        }
        if (orderId != null) {
            if (!orderId.equals(expectedOrderId)) {
                throw new IllegalStateException("Reservation belongs to another order");
            }
            return this;
        }
        requireHeld();
        return new PointReservation(id, memberId, reservationKey, checkoutId, attemptId, expectedOrderId, amount,
                protectedPrincipal, reservedAt, epoch, state, Math.incrementExact(version));
    }

    PointReservation complete(PointReservationState terminalState, UUID expectedOrderId) {
        requireHeld();
        if (terminalState == PointReservationState.HELD || (terminalState == PointReservationState.CONSUMED
                && (orderId == null || !orderId.equals(expectedOrderId)))
                || (orderId != null && !orderId.equals(expectedOrderId))) {
            throw new IllegalArgumentException("Invalid reservation terminal state");
        }
        return new PointReservation(id, memberId, reservationKey, checkoutId, attemptId, expectedOrderId, amount, 0,
                reservedAt, epoch, terminalState, Math.incrementExact(version));
    }

    void requireHeld() {
        if (state != PointReservationState.HELD) {
            throw new IllegalStateException("Reservation is not held");
        }
    }
}
