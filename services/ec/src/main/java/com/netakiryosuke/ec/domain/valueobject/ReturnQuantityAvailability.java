package com.netakiryosuke.ec.domain.valueobject;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

public record ReturnQuantityAvailability(
        @Positive
        @Max(9_007_199_254_740_991L)
        long shippedQuantity,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long completedReturnQuantity,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long reservedReturnQuantity
) {
    public ReturnQuantityAvailability(long shippedQuantity, long completedReturnQuantity, long reservedReturnQuantity) {
        this.shippedQuantity = shippedQuantity;
        this.completedReturnQuantity = completedReturnQuantity;
        this.reservedReturnQuantity = reservedReturnQuantity;
        DomainValidator.validate(this);
        if (completedReturnQuantity > shippedQuantity
                || reservedReturnQuantity > shippedQuantity - completedReturnQuantity) {
            throw new IllegalArgumentException("Return quantities exceed shipped quantity");
        }
    }

    public long availableQuantity() {
        return shippedQuantity - completedReturnQuantity - reservedReturnQuantity;
    }

    public boolean canReserve(long quantity) {
        return quantity > 0 && quantity <= availableQuantity();
    }
}
