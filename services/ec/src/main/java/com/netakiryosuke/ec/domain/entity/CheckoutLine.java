package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.validation.CodePointLength;
import com.netakiryosuke.ec.domain.validation.DomainValidator;
import com.netakiryosuke.ec.domain.valueobject.PriceType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigInteger;
import java.util.UUID;

public record CheckoutLine(
        @NotNull
        UUID checkoutId,
        @NotNull
        UUID lineId,
        @NotNull
        UUID cartId,
        @NotNull
        UUID skuId,
        @Positive
        @Max(9_007_199_254_740_991L)
        long quantity,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long cartLineVersion,
        @NotNull
        UUID commonCategoryId,
        @NotNull
        @CodePointLength(min = 1, max = 200)
        String categoryName,
        @NotNull
        @CodePointLength(min = 1, max = 200)
        String skuName,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long productVersion,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long priceYen,
        @NotNull
        PriceType priceType,
        @NotNull
        UUID priceVersionId,
        @NotNull
        UUID taxVersionId,
        @NotNull
        @CodePointLength(min = 1, max = 200)
        String pointRuleVersion,
        @PositiveOrZero
        @Max(10000)
        int quoteTaxRateBps,
        boolean commonPointEarnAllowed,
        boolean commonPointRedeemAllowed,
        boolean ecPointEarnAllowed,
        boolean ecPointRedeemAllowed,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long grossAmount,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long usedPoints,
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
        long estimatedEarnedPoints
) {
    public CheckoutLine(UUID checkoutId, UUID lineId, UUID cartId, UUID skuId, long quantity, long cartLineVersion,
            UUID commonCategoryId, String categoryName, String skuName, long productVersion, long priceYen,
            PriceType priceType, UUID priceVersionId, UUID taxVersionId, String pointRuleVersion,
            int quoteTaxRateBps, boolean commonPointEarnAllowed, boolean commonPointRedeemAllowed,
            boolean ecPointEarnAllowed, boolean ecPointRedeemAllowed, long grossAmount, long usedPoints,
            long chargeAmount, long taxAmount, long netAmount, long estimatedEarnedPoints) {
        this.checkoutId = checkoutId;
        this.lineId = lineId;
        this.cartId = cartId;
        this.skuId = skuId;
        this.quantity = quantity;
        this.cartLineVersion = cartLineVersion;
        this.commonCategoryId = commonCategoryId;
        this.categoryName = categoryName;
        this.skuName = skuName;
        this.productVersion = productVersion;
        this.priceYen = priceYen;
        this.priceType = priceType;
        this.priceVersionId = priceVersionId;
        this.taxVersionId = taxVersionId;
        this.pointRuleVersion = pointRuleVersion;
        this.quoteTaxRateBps = quoteTaxRateBps;
        this.commonPointEarnAllowed = commonPointEarnAllowed;
        this.commonPointRedeemAllowed = commonPointRedeemAllowed;
        this.ecPointEarnAllowed = ecPointEarnAllowed;
        this.ecPointRedeemAllowed = ecPointRedeemAllowed;
        this.grossAmount = grossAmount;
        this.usedPoints = usedPoints;
        this.chargeAmount = chargeAmount;
        this.taxAmount = taxAmount;
        this.netAmount = netAmount;
        this.estimatedEarnedPoints = estimatedEarnedPoints;
        DomainValidator.validate(this);
        validateGrossAmount();
        if (usedPoints > grossAmount || grossAmount - usedPoints != chargeAmount
                || (!pointRedeemAllowed() && usedPoints != 0)
                || taxAmount > chargeAmount || chargeAmount - taxAmount != netAmount
                || ((!pointEarnAllowed() || netAmount == 0) && estimatedEarnedPoints != 0)) {
            throw new IllegalArgumentException("Checkout line amounts are inconsistent");
        }
        BigInteger numerator = BigInteger.valueOf(chargeAmount).multiply(BigInteger.valueOf(quoteTaxRateBps));
        BigInteger[] tax = numerator.divideAndRemainder(BigInteger.valueOf(10000 + quoteTaxRateBps));
        long wholeYenTax = tax[0].longValueExact();
        if (taxAmount != wholeYenTax && (tax[1].signum() == 0 || taxAmount != wholeYenTax + 1)) {
            throw new IllegalArgumentException("Checkout line tax allocation is inconsistent");
        }
    }

    private void validateGrossAmount() {
        BigInteger baseAmount = BigInteger.valueOf(priceYen).multiply(BigInteger.valueOf(quantity));
        BigInteger gross = BigInteger.valueOf(grossAmount);
        if (priceType == PriceType.INCLUSIVE) {
            if (!gross.equals(baseAmount)) {
                throw new IllegalArgumentException("Checkout line inclusive price is inconsistent");
            }
            return;
        }
        BigInteger[] quoteTax = baseAmount.multiply(BigInteger.valueOf(quoteTaxRateBps))
                .divideAndRemainder(BigInteger.valueOf(10000));
        BigInteger wholeYenGross = baseAmount.add(quoteTax[0]);
        if (!gross.equals(wholeYenGross)
                && (quoteTax[1].signum() == 0 || !gross.equals(wholeYenGross.add(BigInteger.ONE)))) {
            throw new IllegalArgumentException("Checkout line exclusive price is inconsistent");
        }
    }

    public boolean pointEarnAllowed() {
        return commonPointEarnAllowed && ecPointEarnAllowed;
    }

    public boolean pointRedeemAllowed() {
        return commonPointRedeemAllowed && ecPointRedeemAllowed;
    }
}
