package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import com.netakiryosuke.productmaster.domain.repository.SkuCostRepository;
import com.netakiryosuke.productmaster.domain.valueobject.SkuCostId;
import com.netakiryosuke.productmaster.domain.valueobject.SkuId;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SkuCostApplicationService {
    private static final int MAX_BATCH_SIZE = 100;
    private final SkuCostRepository skuCostRepository;

    public SkuCostApplicationService(SkuCostRepository skuCostRepository) {
        this.skuCostRepository = skuCostRepository;
    }

    @Transactional(readOnly = true)
    public SkuCost lookup(SkuCostId skuCostId) {
        if (skuCostId == null) {
            throw new IllegalArgumentException("Invalid cost version reference");
        }
        return skuCostRepository.findById(skuCostId.value())
                .orElseThrow(ProductResourceNotFoundException::new);
    }

    @Transactional(readOnly = true)
    public List<SkuCost> lookupEffectiveCosts(List<SkuId> skuIds, Instant shipmentOccurredAt) {
        if (skuIds == null || skuIds.isEmpty() || skuIds.size() > MAX_BATCH_SIZE
                || skuIds.stream().anyMatch(Objects::isNull) || shipmentOccurredAt == null) {
            throw new IllegalArgumentException("Invalid effective cost lookup");
        }
        List<UUID> requestedSkuIds = skuIds.stream().map(SkuId::value).toList();
        Set<UUID> requestedSkuIdSet = new HashSet<>(requestedSkuIds);
        if (requestedSkuIdSet.size() != requestedSkuIds.size()) {
            throw new IllegalArgumentException("Duplicate SKU reference");
        }

        List<SkuCost> effectiveCosts = skuCostRepository.findBySkuIdInAndEffectiveAt(requestedSkuIds, shipmentOccurredAt);
        Map<UUID, SkuCost> effectiveCostsBySkuId = new HashMap<>();
        for (SkuCost skuCost : effectiveCosts) {
            if (!requestedSkuIdSet.contains(skuCost.skuId()) || !skuCost.isEffectiveAt(shipmentOccurredAt)
                    || effectiveCostsBySkuId.putIfAbsent(skuCost.skuId(), skuCost) != null) {
                throw new EffectiveSkuCostConflictException();
            }
        }
        if (effectiveCostsBySkuId.size() != requestedSkuIds.size()) {
            throw new ProductResourceNotFoundException();
        }
        return requestedSkuIds.stream().map(effectiveCostsBySkuId::get).toList();
    }
}
