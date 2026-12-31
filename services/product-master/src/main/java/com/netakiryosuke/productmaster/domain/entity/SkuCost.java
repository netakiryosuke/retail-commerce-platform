package com.netakiryosuke.productmaster.domain.entity;

import com.netakiryosuke.productmaster.domain.validation.DomainValidator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.util.UUID;

// 商品集約・公開SKUには原価を保持しない。原価権限で扱う独立した版。
public record SkuCost(
        @NotNull
        UUID id,
        @NotNull
        UUID skuId,
        @PositiveOrZero
        @Max(9007199254740991L)
        long unitCostYen,
        @NotNull
        Instant effectiveFrom,
        Instant effectiveTo,
        @PositiveOrZero
        long version,
        @NotNull
        Instant updatedAt
) {
    public SkuCost(UUID id, UUID skuId, long unitCostYen, Instant effectiveFrom, Instant effectiveTo,
            long version, Instant updatedAt) {
        this.id = id;
        this.skuId = skuId;
        this.unitCostYen = unitCostYen;
        this.effectiveFrom = effectiveFrom;
        this.effectiveTo = effectiveTo;
        this.version = version;
        this.updatedAt = updatedAt;
        DomainValidator.validate(this);
        if (effectiveTo != null && !effectiveTo.isAfter(effectiveFrom)) {
            throw new IllegalArgumentException("Invalid cost period");
        }
    }

    public boolean isEffectiveAt(Instant instant) {
        return !instant.isBefore(effectiveFrom) && (effectiveTo == null || instant.isBefore(effectiveTo));
    }

    public boolean overlaps(SkuCost other) {
        return skuId.equals(other.skuId())
                && (effectiveTo == null || other.effectiveFrom().isBefore(effectiveTo))
                && (other.effectiveTo() == null || effectiveFrom.isBefore(other.effectiveTo()));
    }

    public SkuCost updateFuture(long unitCostYen, Instant effectiveFrom, Instant effectiveTo, Instant now) {
        if (!this.effectiveFrom.isAfter(now) || effectiveFrom == null || !effectiveFrom.isAfter(now)) {
            throw new IllegalStateException("Only a future cost version may change");
        }
        return new SkuCost(id, skuId, unitCostYen, effectiveFrom, effectiveTo, Math.incrementExact(version), now);
    }

    public SkuCost closeForSuccessor(Instant successorFrom, Instant now) {
        if (effectiveTo != null || !successorFrom.isAfter(effectiveFrom) || !successorFrom.isAfter(now)) {
            throw new IllegalStateException("Only an open cost version may be closed prospectively");
        }
        return new SkuCost(id, skuId, unitCostYen, effectiveFrom, successorFrom, Math.incrementExact(version), now);
    }

    @Override
    public String toString() {
        return "SkuCost[private]";
    }
}
