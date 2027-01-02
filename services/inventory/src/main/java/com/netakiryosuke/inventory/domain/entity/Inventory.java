package com.netakiryosuke.inventory.domain.entity;

import com.netakiryosuke.inventory.domain.InventoryLimits;
import com.netakiryosuke.inventory.domain.validation.DomainValidator;
import com.netakiryosuke.inventory.domain.valueobject.InventoryAdjustmentKind;
import com.netakiryosuke.inventory.domain.valueobject.InventoryAvailability;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReturnLine;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record Inventory(
        @NotNull
        @Valid
        SkuId skuId,
        @PositiveOrZero
        @Max(InventoryLimits.MAX_QUANTITY)
        long onHand,
        @PositiveOrZero
        @Max(InventoryLimits.MAX_QUANTITY)
        Long effectiveReserved,
        @PositiveOrZero
        @Max(InventoryLimits.MAX_QUANTITY)
        long version,
        @NotNull
        Instant updatedAt,
        Instant evaluatedAt
) {
    public Inventory(SkuId skuId, long onHand, long version, Instant updatedAt) {
        this(skuId, onHand, null, version, updatedAt, null);
    }

    public Inventory(SkuId skuId, long onHand, long effectiveReserved, long version, Instant updatedAt, Instant evaluatedAt) {
        this(skuId, onHand, Long.valueOf(effectiveReserved), version, updatedAt, evaluatedAt);
    }

    public Inventory(SkuId skuId, long onHand, Long effectiveReserved, long version, Instant updatedAt, Instant evaluatedAt) {
        this.skuId = skuId;
        this.onHand = onHand;
        this.effectiveReserved = effectiveReserved;
        this.version = version;
        this.updatedAt = updatedAt;
        this.evaluatedAt = evaluatedAt;
        DomainValidator.validate(this);
        if ((effectiveReserved == null) != (evaluatedAt == null)) {
            throw new IllegalArgumentException("Inventory evaluation is incomplete");
        }
        if (updatedAt.getNano() % 1_000 != 0 || (evaluatedAt != null && evaluatedAt.getNano() % 1_000 != 0)) {
            throw new IllegalArgumentException("Invalid inventory time precision");
        }
        if (effectiveReserved != null && effectiveReserved > onHand) {
            throw new IllegalArgumentException("Reserved quantity exceeds stock");
        }
    }

    public static Inventory register(SkuId skuId, Instant now) {
        Instant registeredAt = now.truncatedTo(ChronoUnit.MICROS);
        return new Inventory(skuId, 0, 0, 0, registeredAt, registeredAt);
    }

    public Inventory evaluate(List<InventoryReservation> reservations, Instant evaluationTime) {
        Objects.requireNonNull(evaluationTime);
        if (evaluatedAt != null && evaluationTime.isBefore(evaluatedAt)) {
            throw new IllegalArgumentException("Inventory evaluation time cannot move backwards");
        }
        Objects.requireNonNull(reservations);
        Set<ReservationId> reservationIds = new HashSet<>();
        long reserved = 0;
        for (InventoryReservation reservation : reservations) {
            if (reservation == null || !reservationIds.add(reservation.id())) {
                throw new IllegalArgumentException("Invalid or duplicate inventory reservation");
            }
            reserved = Math.addExact(reserved, reservation.evaluate(evaluationTime).effectiveReservedQuantity(skuId));
        }
        return new Inventory(skuId, onHand, reserved, version, updatedAt, evaluationTime);
    }

    public Long effectiveReserved() {
        if (effectiveReserved == null) {
            throw new IllegalStateException("Inventory has not been evaluated");
        }
        return effectiveReserved;
    }

    public long available() {
        return onHand - effectiveReserved();
    }

    public InventoryAvailability availability() {
        return new InventoryAvailability(skuId, available(), evaluatedAt);
    }

    public Inventory adjust(long quantityDelta, InventoryAdjustmentKind adjustmentKind, Instant now) {
        Objects.requireNonNull(adjustmentKind).validateDelta(quantityDelta);
        long resultingOnHand = Math.addExact(onHand, quantityDelta);
        if (resultingOnHand < effectiveReserved()) {
            throw new IllegalStateException("Adjustment would consume reserved stock");
        }
        return new Inventory(skuId, resultingOnHand, effectiveReserved, Math.incrementExact(version),
                now.truncatedTo(ChronoUnit.MICROS), evaluatedAt);
    }

    /**
     * 元出荷の累積返品上限を照合済みの再販可能数量を戻す。
     * 残高更新と返品履歴の記録は呼出元で同一トランザクションに含める。
     */
    public Inventory receiveReturn(InventoryReturnLine line, Instant now) {
        Objects.requireNonNull(line);
        if (!skuId.equals(line.skuId())) {
            throw new IllegalArgumentException("Inventory return SKU mismatch");
        }
        return new Inventory(skuId, Math.addExact(onHand, line.quantity()), effectiveReserved(),
                Math.incrementExact(version), now.truncatedTo(ChronoUnit.MICROS), evaluatedAt);
    }
}
