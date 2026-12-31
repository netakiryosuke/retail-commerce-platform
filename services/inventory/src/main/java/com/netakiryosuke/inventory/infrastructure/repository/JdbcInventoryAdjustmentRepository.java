package com.netakiryosuke.inventory.infrastructure.repository;

import com.netakiryosuke.inventory.domain.entity.InventoryAdjustment;
import com.netakiryosuke.inventory.domain.repository.InventoryAdjustmentRepository;
import com.netakiryosuke.inventory.domain.valueobject.AdjustmentId;
import com.netakiryosuke.inventory.domain.valueobject.InventoryAdjustmentKind;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcInventoryAdjustmentRepository implements InventoryAdjustmentRepository {
    private final JdbcClient jdbcClient;

    public JdbcInventoryAdjustmentRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public Optional<InventoryAdjustment> findById(AdjustmentId adjustmentId) {
        return jdbcClient
                .sql("""
                        SELECT
                            id,
                            sku_id,
                            delta,
                            resulting_on_hand,
                            kind,
                            reason_code,
                            actor_ref,
                            occurred_at
                        FROM inventory.inventory_adjustments
                        WHERE id = :adjustmentId
                        """)
                .param("adjustmentId", adjustmentId.value())
                .query(JdbcInventoryAdjustmentRepository::mapAdjustment)
                .optional();
    }

    private static InventoryAdjustment mapAdjustment(ResultSet row, int rowNumber) throws SQLException {
        return new InventoryAdjustment(
                new AdjustmentId(row.getObject("id", UUID.class)),
                new SkuId(row.getObject("sku_id", UUID.class)),
                row.getObject("delta", Long.class),
                row.getObject("resulting_on_hand", Long.class),
                kind(row.getString("kind")),
                row.getString("reason_code"),
                row.getString("actor_ref"),
                row.getObject("occurred_at", OffsetDateTime.class).toInstant());
    }

    private static InventoryAdjustmentKind kind(String value) {
        return switch (value) {
            case "RECEIPT" -> InventoryAdjustmentKind.RECEIPT;
            case "CORRECTION" -> InventoryAdjustmentKind.CORRECTION;
            default -> throw new IllegalStateException("Invalid stored adjustment kind");
        };
    }
}
