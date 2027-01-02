package com.netakiryosuke.ec.domain.valueobject;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.PositiveOrZero;

public record CheckoutAmounts(
        @PositiveOrZero @Max(9_007_199_254_740_991L) long grossAmount,
        @PositiveOrZero @Max(9_007_199_254_740_991L) long pointDiscountAmount,
        @PositiveOrZero @Max(9_007_199_254_740_991L) long shippingAmount,
        @PositiveOrZero @Max(9_007_199_254_740_991L) long chargeAmount,
        @PositiveOrZero @Max(9_007_199_254_740_991L) long taxAmount,
        @PositiveOrZero @Max(9_007_199_254_740_991L) long netAmount,
        @PositiveOrZero @Max(9_007_199_254_740_991L) long estimatedEarnedPoints
) {
    public CheckoutAmounts(long grossAmount, long pointDiscountAmount, long shippingAmount, long chargeAmount,
            long taxAmount, long netAmount, long estimatedEarnedPoints) {
        this.grossAmount = grossAmount;
        this.pointDiscountAmount = pointDiscountAmount;
        this.shippingAmount = shippingAmount;
        this.chargeAmount = chargeAmount;
        this.taxAmount = taxAmount;
        this.netAmount = netAmount;
        this.estimatedEarnedPoints = estimatedEarnedPoints;
        DomainValidator.validate(this);
        if (pointDiscountAmount > grossAmount || Math.addExact(grossAmount - pointDiscountAmount, shippingAmount)
                != chargeAmount || taxAmount > chargeAmount || chargeAmount - taxAmount != netAmount) {
            throw new IllegalArgumentException("Checkout amounts are inconsistent");
        }
    }
}
