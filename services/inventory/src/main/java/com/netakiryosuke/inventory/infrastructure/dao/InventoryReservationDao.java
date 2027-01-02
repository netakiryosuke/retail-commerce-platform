package com.netakiryosuke.inventory.infrastructure.dao;

import com.netakiryosuke.inventory.infrastructure.dto.InventoryReservationRow;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class InventoryReservationDao {
    private final JdbcClient jdbcClient;

    public InventoryReservationDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public List<InventoryReservationRow> selectById(UUID reservationId) {
        return jdbcClient.sql("""
                SELECT
                    inventory_reservations.id,
                    inventory_reservations.checkout_id,
                    inventory_reservations.order_id,
                    inventory_reservations.state,
                    inventory_reservations.created_at,
                    inventory_reservations.expires_at,
                    inventory_reservations.version,
                    inventory_reservations.release_reason,
                    inventory_reservation_lines.sku_id,
                    inventory_reservation_lines.quantity
                FROM inventory.inventory_reservations
                LEFT JOIN inventory.inventory_reservation_lines
                    ON inventory_reservation_lines.reservation_id = inventory_reservations.id
                WHERE inventory_reservations.id = :reservationId
                ORDER BY inventory_reservation_lines.sku_id
                """)
                .param("reservationId", reservationId)
                .query(InventoryReservationRow.class)
                .list();
    }

    public Optional<UUID> lockById(UUID reservationId) {
        return jdbcClient.sql("""
                SELECT id
                FROM inventory.inventory_reservations
                WHERE id = :reservationId
                FOR UPDATE
                """)
                .param("reservationId", reservationId)
                .query(UUID.class)
                .optional();
    }

    public int insert(InventoryReservationRow row) {
        return jdbcClient.sql("""
                INSERT INTO inventory.inventory_reservations (
                    id, checkout_id, order_id, state, created_at, expires_at, version, release_reason
                )
                VALUES (
                    :id, :checkoutId, :orderId, :state, :createdAt, :expiresAt, :version, :releaseReason
                )
                """)
                .param("id", row.id())
                .param("checkoutId", row.checkoutId())
                .param("orderId", row.orderId())
                .param("state", row.state())
                .param("createdAt", row.createdAt())
                .param("expiresAt", row.expiresAt())
                .param("version", row.version())
                .param("releaseReason", row.releaseReason())
                .update();
    }

    public int insertLine(UUID reservationId, UUID skuId, long quantity) {
        return jdbcClient.sql("""
                INSERT INTO inventory.inventory_reservation_lines (reservation_id, sku_id, quantity)
                VALUES (:reservationId, :skuId, :quantity)
                """)
                .param("reservationId", reservationId)
                .param("skuId", skuId)
                .param("quantity", quantity)
                .update();
    }

    public int update(InventoryReservationRow row, long expectedVersion) {
        return jdbcClient.sql("""
                UPDATE inventory.inventory_reservations
                SET order_id = :orderId,
                    state = :state,
                    expires_at = :expiresAt,
                    version = :version,
                    release_reason = :releaseReason
                WHERE id = :id
                    AND version = :expectedVersion
                """)
                .param("orderId", row.orderId())
                .param("state", row.state())
                .param("expiresAt", row.expiresAt())
                .param("version", row.version())
                .param("releaseReason", row.releaseReason())
                .param("id", row.id())
                .param("expectedVersion", expectedVersion)
                .update();
    }

    public List<InventoryReservationRow> selectByCheckoutId(UUID checkoutId) {
        return jdbcClient.sql("""
                SELECT
                    inventory_reservations.id,
                    inventory_reservations.checkout_id,
                    inventory_reservations.order_id,
                    inventory_reservations.state,
                    inventory_reservations.created_at,
                    inventory_reservations.expires_at,
                    inventory_reservations.version,
                    inventory_reservations.release_reason,
                    inventory_reservation_lines.sku_id,
                    inventory_reservation_lines.quantity
                FROM inventory.inventory_reservations
                LEFT JOIN inventory.inventory_reservation_lines
                    ON inventory_reservation_lines.reservation_id = inventory_reservations.id
                WHERE inventory_reservations.checkout_id = :checkoutId
                ORDER BY inventory_reservation_lines.sku_id
                """)
                .param("checkoutId", checkoutId)
                .query(InventoryReservationRow.class)
                .list();
    }

    public List<InventoryReservationRow> selectBySkuIds(List<UUID> skuIds) {
        return jdbcClient.sql("""
                SELECT
                    inventory_reservations.id,
                    inventory_reservations.checkout_id,
                    inventory_reservations.order_id,
                    inventory_reservations.state,
                    inventory_reservations.created_at,
                    inventory_reservations.expires_at,
                    inventory_reservations.version,
                    inventory_reservations.release_reason,
                    inventory_reservation_lines.sku_id,
                    inventory_reservation_lines.quantity
                FROM inventory.inventory_reservations
                INNER JOIN inventory.inventory_reservation_lines
                    ON inventory_reservation_lines.reservation_id = inventory_reservations.id
                WHERE EXISTS (
                    SELECT matching_lines.reservation_id
                    FROM inventory.inventory_reservation_lines AS matching_lines
                    WHERE matching_lines.reservation_id = inventory_reservations.id
                        AND matching_lines.sku_id IN (:skuIds)
                )
                ORDER BY
                    inventory_reservations.id,
                    inventory_reservation_lines.sku_id
                """)
                .param("skuIds", skuIds)
                .query(InventoryReservationRow.class)
                .list();
    }
}
