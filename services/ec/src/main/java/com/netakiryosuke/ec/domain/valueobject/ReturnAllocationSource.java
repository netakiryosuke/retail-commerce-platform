package com.netakiryosuke.ec.domain.valueobject;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record ReturnAllocationSource(
        @NotNull
        UUID originalShipmentId,
        @NotNull
        UUID originalLineId,
        @Positive
        @Max(9_007_199_254_740_991L)
        long shippedQuantity,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long completedQuantity,
        @NotNull
        @Valid
        ReturnAllocation original,
        @NotNull
        @Valid
        ReturnAllocation remaining
) {
    public ReturnAllocationSource(UUID originalShipmentId, UUID originalLineId, long shippedQuantity,
            long completedQuantity, ReturnAllocation original, ReturnAllocation remaining) {
        this.originalShipmentId = originalShipmentId;
        this.originalLineId = originalLineId;
        this.shippedQuantity = shippedQuantity;
        this.completedQuantity = completedQuantity;
        this.original = original;
        this.remaining = remaining;
        DomainValidator.validate(this);
        if (completedQuantity >= shippedQuantity
                || !remaining.equals(original.provisionalAllocationForUnits(shippedQuantity, completedQuantity,
                        shippedQuantity - completedQuantity))) {
            throw new IllegalArgumentException("Remaining return allocation conflicts with original shipment");
        }
    }
}
