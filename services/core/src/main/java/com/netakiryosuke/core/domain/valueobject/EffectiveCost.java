package com.netakiryosuke.core.domain.valueobject;

import com.netakiryosuke.core.domain.validation.DomainValidator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public record EffectiveCost(
        @NotNull
        UUID skuId,
        @NotNull
        @Valid
        CostSnapshot snapshot,
        @NotNull
        Instant effectiveFrom,
        Instant effectiveTo) {

    public EffectiveCost(UUID skuId, CostSnapshot snapshot, Instant effectiveFrom, Instant effectiveTo) {
        this.skuId = skuId;
        this.snapshot = snapshot;
        this.effectiveFrom = effectiveFrom;
        this.effectiveTo = effectiveTo;
        DomainValidator.validate(this);
        if (effectiveTo != null && !effectiveFrom.isBefore(effectiveTo)) {
            throw new IllegalArgumentException("Invalid cost effective period");
        }
    }

    public static Map<UUID, CostSnapshot> resolve(Set<UUID> requested, Instant occurredAt, List<EffectiveCost> costs) {
        Map<UUID, CostSnapshot> result = new HashMap<>();
        for (EffectiveCost cost : costs) {
            if (cost == null || !requested.contains(cost.skuId()) || occurredAt.isBefore(cost.effectiveFrom())
                    || (cost.effectiveTo() != null && !occurredAt.isBefore(cost.effectiveTo()))
                    || result.putIfAbsent(cost.skuId(), cost.snapshot()) != null) {
                throw new IllegalStateException("Invalid effective cost result");
            }
        }
        if (!result.keySet().equals(requested)) {
            throw new IllegalStateException("Effective cost result is incomplete");
        }
        return Map.copyOf(result);
    }

    @Override
    public String toString() {
        return "EffectiveCost[redacted]";
    }
}
