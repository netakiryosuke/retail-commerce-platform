package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SkuCostRepository {
    Optional<SkuCost> findById(UUID skuCostId);

    // 対象SKUの原価期間を同じトランザクションで直列化する。
    List<SkuCost> findBySkuIdForUpdate(UUID skuId);

    void insert(SkuCost skuCost);

    void update(SkuCost skuCost, long expectedVersion);
}
