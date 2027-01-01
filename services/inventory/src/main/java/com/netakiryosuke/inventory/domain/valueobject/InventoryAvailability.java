package com.netakiryosuke.inventory.domain.valueobject;

import com.netakiryosuke.inventory.domain.InventoryLimits;
import com.netakiryosuke.inventory.domain.validation.DomainValidator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;

public record InventoryAvailability(
        @NotNull
        @Valid
        SkuId skuId,
        @PositiveOrZero
        @Max(InventoryLimits.MAX_QUANTITY)
        long available,
        @NotNull
        Instant evaluatedAt
) {
    public InventoryAvailability(SkuId skuId, long available, Instant evaluatedAt) {
        this.skuId = skuId;
        this.available = available;
        this.evaluatedAt = evaluatedAt;
        DomainValidator.validate(this);
        if (evaluatedAt.getNano() % 1_000 != 0) {
            throw new IllegalArgumentException("Invalid inventory time precision");
        }
    }

    public static InventoryAvailability unregistered(SkuId skuId, Instant evaluatedAt) {
        return new InventoryAvailability(skuId, 0, evaluatedAt);
    }
}
