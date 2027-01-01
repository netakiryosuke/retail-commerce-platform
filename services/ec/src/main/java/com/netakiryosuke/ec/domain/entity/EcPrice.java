package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import com.netakiryosuke.ec.domain.valueobject.PriceType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record EcPrice(
        @NotNull
        UUID id,
        @NotNull
        UUID ecProductId,
        @NotNull
        UUID skuId,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long amount,
        @NotNull
        PriceType priceType,
        @NotNull
        Instant effectiveFrom,
        Instant effectiveTo,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long version
) {
    public EcPrice(UUID id, UUID ecProductId, UUID skuId, long amount, PriceType priceType,
            Instant effectiveFrom, Instant effectiveTo, long version) {
        this.id = id;
        this.ecProductId = ecProductId;
        this.skuId = skuId;
        this.amount = amount;
        this.priceType = priceType;
        this.effectiveFrom = effectiveFrom;
        this.effectiveTo = effectiveTo;
        this.version = version;
        DomainValidator.validate(this);
        if (effectiveTo != null && !effectiveTo.isAfter(effectiveFrom)) {
            throw new IllegalArgumentException("EC価格の適用期間が不正です");
        }
    }

    public BigDecimal unroundedReferenceTaxIncludedYen(int taxRateBps) {
        if (taxRateBps < 0 || taxRateBps > 10000) {
            throw new IllegalArgumentException("EC参考価格の税率が不正です");
        }
        BigDecimal storedAmount = BigDecimal.valueOf(amount);
        if (priceType == PriceType.INCLUSIVE) {
            return storedAmount;
        }
        return storedAmount.multiply(BigDecimal.ONE.add(BigDecimal.valueOf(taxRateBps, 4)));
    }

    public boolean isEffectiveAt(Instant effectiveAt) {
        Objects.requireNonNull(effectiveAt);
        return !effectiveAt.isBefore(effectiveFrom)
                && (effectiveTo == null || effectiveAt.isBefore(effectiveTo));
    }
}
