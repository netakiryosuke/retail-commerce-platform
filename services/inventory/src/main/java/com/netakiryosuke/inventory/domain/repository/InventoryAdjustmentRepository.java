package com.netakiryosuke.inventory.domain.repository;

import com.netakiryosuke.inventory.domain.entity.InventoryAdjustment;
import com.netakiryosuke.inventory.domain.valueobject.AdjustmentId;
import java.util.Optional;

public interface InventoryAdjustmentRepository {
    Optional<InventoryAdjustment> findById(AdjustmentId adjustmentId);

    InventoryAdjustment save(InventoryAdjustment adjustment);
}
