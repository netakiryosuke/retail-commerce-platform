package com.netakiryosuke.inventory.infrastructure.repository;

import com.netakiryosuke.inventory.domain.entity.InventoryOperation;
import com.netakiryosuke.inventory.domain.repository.InventoryOperationRepository;
import com.netakiryosuke.inventory.domain.valueobject.InventoryOperationKind;
import com.netakiryosuke.inventory.infrastructure.dao.InventoryOperationDao;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcInventoryOperationRepository implements InventoryOperationRepository {
    private final InventoryOperationDao inventoryOperationDao;

    public JdbcInventoryOperationRepository(InventoryOperationDao inventoryOperationDao) {
        this.inventoryOperationDao = inventoryOperationDao;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<InventoryOperation> findByClientScopeAndOperationAndKeyHash(String clientScope, InventoryOperationKind operation, String keyHash) {
        inventoryOperationDao.lock(Long.parseUnsignedLong(keyHash.substring(0, 16), 16));
        return inventoryOperationDao.select(clientScope, operation.name(), keyHash).map(row -> {
            if (!Objects.equals("SUCCEEDED", row.resultStatus())) {
                throw new IllegalStateException("Unrecognized inventory operation result");
            }
            UUID resultRef = UUID.fromString(row.resultRef());
            if (!Objects.equals(resultRef.toString(), row.resultRef())) {
                throw new IllegalStateException("Invalid inventory operation result reference");
            }
            return new InventoryOperation(row.clientScope(), InventoryOperationKind.valueOf(row.operation()),
                    row.keyHash(), row.inputHash(), resultRef, row.completedAt().toInstant());
        });
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public InventoryOperation save(InventoryOperation operation) {
        int affected = inventoryOperationDao.insert(new InventoryOperationDao.OperationRow(operation.clientScope(),
                operation.operation().name(), operation.keyHash(), operation.inputHash(), operation.resultRef().toString(),
                "SUCCEEDED", operation.completedAt().atOffset(ZoneOffset.UTC)));
        if (affected != 1) {
            throw new IllegalStateException("Unexpected inventory operation insert count");
        }
        return operation;
    }
}
