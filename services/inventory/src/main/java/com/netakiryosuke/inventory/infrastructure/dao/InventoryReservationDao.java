package com.netakiryosuke.inventory.infrastructure.dao;

import com.netakiryosuke.inventory.infrastructure.dto.InventoryReservationRow;
import java.util.List;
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
