package com.netakiryosuke.inventory.domain.repository;

import com.netakiryosuke.inventory.domain.entity.InventoryOperation;
import com.netakiryosuke.inventory.domain.valueobject.InventoryOperationKind;
import java.util.Optional;

public interface InventoryOperationRepository {
    Optional<InventoryOperation> findByClientScopeAndOperationAndKeyHash(String clientScope, InventoryOperationKind operation, String keyHash);

    InventoryOperation save(InventoryOperation operation);
}
