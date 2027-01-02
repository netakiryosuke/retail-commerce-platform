package com.netakiryosuke.inventory.domain.entity;

import com.netakiryosuke.inventory.domain.validation.DomainValidator;
import com.netakiryosuke.inventory.domain.valueobject.AttemptId;
import com.netakiryosuke.inventory.domain.valueobject.ExtensionId;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

public record InventoryReservationExtension(
        @NotNull @Valid ExtensionId id,
        @NotNull @Valid ReservationId reservationId,
        @NotNull @Valid AttemptId attemptId,
        @NotNull Instant effectiveExpiresAt,
        @NotNull Instant evaluatedAt,
        boolean extended
) {
    public InventoryReservationExtension(ExtensionId id, ReservationId reservationId, AttemptId attemptId,
            Instant effectiveExpiresAt, Instant evaluatedAt, boolean extended) {
        this.id = id;
        this.reservationId = reservationId;
        this.attemptId = attemptId;
        this.effectiveExpiresAt = effectiveExpiresAt;
        this.evaluatedAt = evaluatedAt;
        this.extended = extended;
        DomainValidator.validate(this);
        if (effectiveExpiresAt.getNano() % 1_000 != 0 || evaluatedAt.getNano() % 1_000 != 0
                || effectiveExpiresAt.isBefore(evaluatedAt.plusSeconds(300))) {
            throw new IllegalArgumentException("Invalid inventory reservation extension");
        }
    }
}
