package com.netakiryosuke.inventory.infrastructure.repository;

import com.netakiryosuke.inventory.domain.entity.Inventory;
import com.netakiryosuke.inventory.domain.repository.InventoryRepository;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import com.netakiryosuke.inventory.infrastructure.dao.InventoryDao;
import com.netakiryosuke.inventory.infrastructure.dto.InventoryRow;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class JdbcInventoryRepository implements InventoryRepository {
    private final InventoryDao dao;
    private final DataSource dataSource;

    public JdbcInventoryRepository(InventoryDao dao, DataSource dataSource) {
        this.dao = dao;
        this.dataSource = dataSource;
    }

    @Override
    public Optional<Inventory> findById(SkuId skuId) {
        return dao.selectById(skuId.value()).map(this::restore);
    }

    @Override
    public List<Inventory> findByIds(List<SkuId> skuIds) {
        List<UUID> ids = skuIds.stream().map(SkuId::value).distinct().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        return dao.selectByIds(ids).stream().map(this::restore).toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Inventory> findByIdsForUpdate(List<SkuId> skuIds) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !TransactionSynchronizationManager.hasResource(dataSource)) {
            throw new IllegalStateException("Inventory reservation requires an inventory write transaction");
        }
        List<UUID> ids = skuIds.stream().map(SkuId::value).distinct().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        return dao.selectByIdsForUpdate(ids).stream().map(this::restore).toList();
    }

    private Inventory restore(InventoryRow row) {
        return new Inventory(new SkuId(row.skuId()), row.onHand(), row.version(), row.updatedAt().toInstant());
    }
}
