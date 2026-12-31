package com.netakiryosuke.inventory.domain.entity;

import com.netakiryosuke.inventory.domain.validation.DomainValidator;
import com.netakiryosuke.inventory.domain.valueobject.InventoryAdjustmentKind;
import com.netakiryosuke.inventory.domain.valueobject.InventoryLimits;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

public record Inventory(
        @NotNull
        @Valid
        SkuId skuId,
        @PositiveOrZero
        @Max(InventoryLimits.MAX_QUANTITY)
        long onHand,
        @PositiveOrZero
        @Max(InventoryLimits.MAX_QUANTITY)
        long effectiveReserved,
        @PositiveOrZero
        @Max(InventoryLimits.MAX_QUANTITY)
        long version,
        @NotNull
        Instant updatedAt
) {
    public Inventory(SkuId skuId, long onHand, long effectiveReserved, long version, Instant updatedAt) {
        this.skuId = skuId;
        this.onHand = onHand;
        this.effectiveReserved = effectiveReserved;
        this.version = version;
        this.updatedAt = updatedAt;
        DomainValidator.validate(this);
        if (updatedAt.getNano() % 1_000 != 0) {
            throw new IllegalArgumentException("Invalid inventory time precision");
        }
        if (effectiveReserved > onHand) {
            throw new IllegalArgumentException("Reserved quantity exceeds stock");
        }
    }

    public static Inventory register(SkuId skuId, Instant now) {
        return new Inventory(skuId, 0, 0, 0, now.truncatedTo(ChronoUnit.MICROS));
    }

    public long available() {
        return onHand - effectiveReserved;
    }

    // effectiveReserved は同じSKUロック・評価時刻の予約明細の集計値。永続残高の独立カウンタではない。
    public Inventory adjust(long quantityDelta, InventoryAdjustmentKind adjustmentKind, Instant now) {
        Objects.requireNonNull(adjustmentKind).validateDelta(quantityDelta);
        long resultingOnHand = Math.addExact(onHand, quantityDelta);
        if (resultingOnHand < effectiveReserved) {
            throw new IllegalStateException("Adjustment would consume reserved stock");
        }
        return new Inventory(skuId, resultingOnHand, effectiveReserved, Math.incrementExact(version), now.truncatedTo(ChronoUnit.MICROS));
    }
}
