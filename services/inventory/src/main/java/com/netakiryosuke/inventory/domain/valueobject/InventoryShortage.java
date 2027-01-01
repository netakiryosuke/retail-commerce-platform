package com.netakiryosuke.inventory.domain.valueobject;

import com.netakiryosuke.inventory.domain.InventoryLimits;
import com.netakiryosuke.inventory.domain.validation.DomainValidator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

public record InventoryShortage(
        @NotNull
        @Valid
        SkuId skuId,
        @Positive
        @Max(InventoryLimits.MAX_QUANTITY)
        long requestedQuantity,
        @PositiveOrZero
        @Max(InventoryLimits.MAX_QUANTITY)
        long availableQuantity
) {
    public InventoryShortage(SkuId skuId, long requestedQuantity, long availableQuantity) {
        this.skuId = skuId;
        this.requestedQuantity = requestedQuantity;
        this.availableQuantity = availableQuantity;
        DomainValidator.validate(this);
        if (availableQuantity >= requestedQuantity) {
            throw new IllegalArgumentException("Inventory shortage requires insufficient quantity");
        }
    }
}
