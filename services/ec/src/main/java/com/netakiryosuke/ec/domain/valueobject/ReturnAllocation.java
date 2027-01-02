package com.netakiryosuke.ec.domain.valueobject;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.PositiveOrZero;

public record ReturnAllocation(
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long grossAmount,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long discountAmount,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long chargeAmount,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long taxAmount,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long netAmount,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long usedPoints,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long earnedPoints
) {
    public ReturnAllocation(long grossAmount, long discountAmount, long chargeAmount, long taxAmount,
            long netAmount, long usedPoints, long earnedPoints) {
        this.grossAmount = grossAmount;
        this.discountAmount = discountAmount;
        this.chargeAmount = chargeAmount;
        this.taxAmount = taxAmount;
        this.netAmount = netAmount;
        this.usedPoints = usedPoints;
        this.earnedPoints = earnedPoints;
        DomainValidator.validate(this);
        if (grossAmount - discountAmount != chargeAmount || chargeAmount - taxAmount != netAmount
                || discountAmount != usedPoints) {
            throw new IllegalArgumentException("Return allocation amounts are inconsistent");
        }
    }

    public boolean isWithin(ReturnAllocation original) {
        return grossAmount <= original.grossAmount && discountAmount <= original.discountAmount
                && chargeAmount <= original.chargeAmount && taxAmount <= original.taxAmount
                && netAmount <= original.netAmount && usedPoints <= original.usedPoints
                && earnedPoints <= original.earnedPoints;
    }

    public static long pointsForUnits(long originalPoints, long shippedQuantity, long completedQuantity,
            long approvedQuantity) {
        if (originalPoints < 0 || originalPoints > 9_007_199_254_740_991L
                || shippedQuantity <= 0 || shippedQuantity > 9_007_199_254_740_991L
                || completedQuantity < 0 || completedQuantity > shippedQuantity
                || approvedQuantity <= 0 || approvedQuantity > shippedQuantity - completedQuantity) {
            throw new IllegalArgumentException("Invalid return allocation quantities");
        }
        long remainder = originalPoints % shippedQuantity;
        return Math.addExact(Math.multiplyExact(originalPoints / shippedQuantity, approvedQuantity),
                Math.min(completedQuantity + approvedQuantity, remainder)
                        - Math.min(completedQuantity, remainder));
    }
}
