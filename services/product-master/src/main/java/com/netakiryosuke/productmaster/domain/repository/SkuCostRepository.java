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

    // 過去・適用済み版の変更可否はApplicationServiceがDomainの期間操作で検証し、同一TXで保存する。
    void update(SkuCost skuCost, long expectedVersion);
}
