package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.validation.CodePointLength;
import com.netakiryosuke.ec.domain.validation.DomainValidator;
import com.netakiryosuke.ec.domain.valueobject.PriceType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record OrderLine(
        @NotNull
        UUID orderId,
        @NotNull
        UUID lineId,
        @NotNull
        UUID sourceCheckoutLineId,
        @NotNull
        UUID skuId,
        @NotNull
        UUID commonCategoryId,
        @NotNull
        @CodePointLength(min = 1, max = 200)
        String categoryName,
        @NotNull
        @CodePointLength(min = 1, max = 200)
        String skuName,
        @Positive
        @Max(9_007_199_254_740_991L)
        long quantity,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long priceYen,
        @NotNull
        PriceType priceType,
        @NotNull
        UUID adoptedPriceVersionId,
        @PositiveOrZero
        @Max(10000)
        int quoteTaxRateBps,
        boolean pointEarnAllowed,
        boolean pointRedeemAllowed,
        @NotNull
        @CodePointLength(min = 1, max = 200)
        String pointRuleVersion,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long grossAmount,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long usedPoints,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long allocatedDiscount,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long chargeAmount
) {
    public OrderLine(UUID orderId, UUID lineId, UUID sourceCheckoutLineId, UUID skuId, UUID commonCategoryId,
            String categoryName, String skuName, long quantity, long priceYen, PriceType priceType,
            UUID adoptedPriceVersionId, int quoteTaxRateBps, boolean pointEarnAllowed, boolean pointRedeemAllowed,
            String pointRuleVersion, long grossAmount, long usedPoints, long allocatedDiscount, long chargeAmount) {
        this.orderId = orderId;
        this.lineId = lineId;
        this.sourceCheckoutLineId = sourceCheckoutLineId;
        this.skuId = skuId;
        this.commonCategoryId = commonCategoryId;
        this.categoryName = categoryName;
        this.skuName = skuName;
        this.quantity = quantity;
        this.priceYen = priceYen;
        this.priceType = priceType;
        this.adoptedPriceVersionId = adoptedPriceVersionId;
        this.quoteTaxRateBps = quoteTaxRateBps;
        this.pointEarnAllowed = pointEarnAllowed;
        this.pointRedeemAllowed = pointRedeemAllowed;
        this.pointRuleVersion = pointRuleVersion;
        this.grossAmount = grossAmount;
        this.usedPoints = usedPoints;
        this.allocatedDiscount = allocatedDiscount;
        this.chargeAmount = chargeAmount;
        DomainValidator.validate(this);
        if (lineId.equals(sourceCheckoutLineId)) {
            throw new IllegalArgumentException("Order line must have its own identifier");
        }
        // 使用ポイントは商品税込額の値引きであり、送料・税内訳の再計算はこの明細では行わない。
        if (usedPoints != allocatedDiscount || allocatedDiscount > grossAmount
                || (!pointRedeemAllowed && usedPoints != 0) || grossAmount - allocatedDiscount != chargeAmount) {
            throw new IllegalArgumentException("Order line amounts are inconsistent");
        }
    }
}
