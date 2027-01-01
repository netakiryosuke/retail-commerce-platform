package com.netakiryosuke.inventory.infrastructure.repository;

import com.netakiryosuke.inventory.domain.entity.Inventory;
import com.netakiryosuke.inventory.domain.repository.InventoryRepository;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import com.netakiryosuke.inventory.infrastructure.dao.InventoryDao;
import com.netakiryosuke.inventory.infrastructure.dto.InventoryRow;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcInventoryRepository implements InventoryRepository {
    private final InventoryDao dao;

    public JdbcInventoryRepository(InventoryDao dao) {
        this.dao = dao;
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

    private Inventory restore(InventoryRow row) {
        return new Inventory(new SkuId(row.skuId()), row.onHand(), row.version(), row.updatedAt().toInstant());
    }
}
