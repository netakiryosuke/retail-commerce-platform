package com.netakiryosuke.inventory.domain.valueobject;

import com.netakiryosuke.inventory.domain.InventoryLimits;
import com.netakiryosuke.inventory.domain.validation.DomainValidator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record InventoryReservationLine(
        @NotNull
        @Valid
        SkuId skuId,
        @Positive
        @Max(InventoryLimits.MAX_QUANTITY)
        long quantity
) {
    public InventoryReservationLine(SkuId skuId, long quantity) {
        this.skuId = skuId;
        this.quantity = quantity;
        DomainValidator.validate(this);
    }
}
