package com.netakiryosuke.inventory.domain.repository;

import com.netakiryosuke.inventory.domain.entity.Inventory;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import java.util.List;
import java.util.Optional;

public interface InventoryRepository {
    Optional<Inventory> findById(SkuId skuId);

    List<Inventory> findByIdsForUpdate(List<SkuId> skuIds);

    List<Inventory> findByIds(List<SkuId> skuIds);
}
