package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SkuCostRepository {
    Optional<SkuCost> findById(UUID skuCostId);

    List<SkuCost> findBySkuIdInAndEffectiveAt(List<UUID> skuIds, Instant shipmentOccurredAt);

    List<SkuCost> findBySkuIdForUpdate(UUID skuId);

    SkuCost save(SkuCost skuCost);
}
