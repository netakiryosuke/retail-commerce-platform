package com.netakiryosuke.inventory.domain.entity;

import com.netakiryosuke.inventory.domain.validation.CodePointLength;
import com.netakiryosuke.inventory.domain.validation.DomainValidator;
import com.netakiryosuke.inventory.domain.valueobject.AdjustmentId;
import com.netakiryosuke.inventory.domain.valueobject.InventoryAdjustmentKind;
import com.netakiryosuke.inventory.domain.valueobject.InventoryLimits;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;

public record InventoryAdjustment(
        @NotNull
        @Valid
        AdjustmentId id,
        @NotNull
        @Valid
        SkuId skuId,
        @Min(-InventoryLimits.MAX_QUANTITY)
        @Max(InventoryLimits.MAX_QUANTITY)
        long delta,
        @PositiveOrZero
        @Max(InventoryLimits.MAX_QUANTITY)
        long resultingOnHand,
        @NotNull
        InventoryAdjustmentKind kind,
        @NotNull
        @CodePointLength(max = 128)
        String reasonCode,
        @NotNull
        @CodePointLength(max = 128)
        String actorRef,
        @NotNull
        Instant occurredAt
) {
    public InventoryAdjustment(AdjustmentId id, SkuId skuId, long delta, long resultingOnHand,
            InventoryAdjustmentKind kind, String reasonCode, String actorRef, Instant occurredAt) {
        this.id = id;
        this.skuId = skuId;
        this.delta = delta;
        this.resultingOnHand = resultingOnHand;
        this.kind = kind;
        this.reasonCode = reasonCode;
        this.actorRef = actorRef;
        this.occurredAt = occurredAt;
        DomainValidator.validate(this);
        if (occurredAt.getNano() % 1_000 != 0) {
            throw new IllegalArgumentException("Invalid inventory time precision");
        }
        kind.validateDelta(delta);
        long previousOnHand = Math.subtractExact(resultingOnHand, delta);
        if (previousOnHand < 0 || previousOnHand > InventoryLimits.MAX_QUANTITY) {
            throw new IllegalArgumentException("Invalid previous stock quantity");
        }
    }
}
