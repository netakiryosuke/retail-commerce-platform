package com.netakiryosuke.inventory.infrastructure.dao;

import com.netakiryosuke.inventory.infrastructure.dto.InventoryRow;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class InventoryDao {
    private final JdbcClient jdbcClient;

    public InventoryDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<InventoryRow> selectById(UUID skuId) {
        return jdbcClient.sql("""
                SELECT
                    sku_id,
                    on_hand,
                    version,
                    updated_at
                FROM inventory.inventory_balances
                WHERE sku_id = :skuId
                """)
                .param("skuId", skuId)
                .query(InventoryRow.class)
                .optional();
    }

    public List<InventoryRow> selectByIds(List<UUID> skuIds) {
        return jdbcClient.sql("""
                SELECT
                    sku_id,
                    on_hand,
                    version,
                    updated_at
                FROM inventory.inventory_balances
                WHERE sku_id IN (:skuIds)
                ORDER BY sku_id
                """)
                .param("skuIds", skuIds)
                .query(InventoryRow.class)
                .list();
    }

    public List<InventoryRow> selectByIdsForUpdate(List<UUID> skuIds) {
        return jdbcClient.sql("""
                SELECT
                    sku_id,
                    on_hand,
                    version,
                    updated_at
                FROM inventory.inventory_balances
                WHERE sku_id IN (:skuIds)
                ORDER BY sku_id
                FOR UPDATE
                """)
                .param("skuIds", skuIds)
                .query(InventoryRow.class)
                .list();
    }
}
