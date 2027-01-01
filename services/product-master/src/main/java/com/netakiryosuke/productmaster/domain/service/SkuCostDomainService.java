package com.netakiryosuke.productmaster.domain.service;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public final class SkuCostDomainService {
    public List<SkuCost> resolveEffectiveCosts(List<UUID> targetSkuIds, Instant shipmentOccurredAt,
            List<SkuCost> effectiveCosts) {
        Set<UUID> targetSkuIdSet = new HashSet<>(targetSkuIds);
        Map<UUID, SkuCost> effectiveCostsBySkuId = new HashMap<>();
        Set<UUID> costVersionIds = new HashSet<>();
        for (SkuCost skuCost : effectiveCosts) {
            if (skuCost == null || !targetSkuIdSet.contains(skuCost.skuId())
                    || !skuCost.isEffectiveAt(shipmentOccurredAt) || !costVersionIds.add(skuCost.id())
                    || effectiveCostsBySkuId.putIfAbsent(skuCost.skuId(), skuCost) != null) {
                throw new ConflictingEffectiveSkuCostsException();
            }
        }
        if (effectiveCostsBySkuId.size() != targetSkuIds.size()) {
            throw new MissingEffectiveSkuCostsException();
        }
        return targetSkuIds.stream().map(effectiveCostsBySkuId::get).toList();
    }
}
