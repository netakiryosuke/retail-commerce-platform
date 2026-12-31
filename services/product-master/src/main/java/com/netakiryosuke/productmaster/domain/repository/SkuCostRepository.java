package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SkuCostRepository {
    Optional<SkuCost> findById(UUID skuCostId);

    List<SkuCost> findBySkuIdInAndEffectiveAt(List<UUID> skuIds, Instant shipmentOccurredAt);

    // 対象SKUの原価期間を同じトランザクションで直列化する。
    List<SkuCost> findBySkuIdForUpdate(UUID skuId);

    // 新規版0はINSERTのみ、版1以上は直前版に対する楽観UPDATEのみ。
    // 過去・適用済み版の変更可否はApplicationServiceがDomainの期間操作で検証する。
    SkuCost save(SkuCost skuCost);
}
