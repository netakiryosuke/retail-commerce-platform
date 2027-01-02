package com.netakiryosuke.inventory.infrastructure.dao;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class InventoryReservationExtensionDao {
    private final JdbcClient jdbcClient;

    public InventoryReservationExtensionDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<ExtensionRow> selectById(UUID id) {
        return jdbcClient.sql("""
                SELECT
                    id,
                    reservation_id,
                    attempt_id,
                    effective_expires_at,
                    evaluated_at,
                    extended
                FROM inventory.inventory_reservation_extensions
                WHERE id = :id
                """)
                .param("id", id)
                .query(ExtensionRow.class)
                .optional();
    }

    public Optional<ExtensionRow> selectByAttempt(UUID reservationId, UUID attemptId) {
        return jdbcClient.sql("""
                SELECT
                    id,
                    reservation_id,
                    attempt_id,
                    effective_expires_at,
                    evaluated_at,
                    extended
                FROM inventory.inventory_reservation_extensions
                WHERE reservation_id = :reservationId AND attempt_id = :attemptId
                """)
                .param("reservationId", reservationId)
                .param("attemptId", attemptId)
                .query(ExtensionRow.class)
                .optional();
    }

    public int insert(ExtensionRow row) {
        return jdbcClient.sql("""
                INSERT INTO inventory.inventory_reservation_extensions (
                    id, reservation_id, attempt_id, effective_expires_at, evaluated_at, extended
                ) VALUES (
                    :id, :reservationId, :attemptId, :expiresAt, :evaluatedAt, :extended
                )
                """)
                .param("id", row.id())
                .param("reservationId", row.reservationId())
                .param("attemptId", row.attemptId())
                .param("expiresAt", row.effectiveExpiresAt())
                .param("evaluatedAt", row.evaluatedAt())
                .param("extended", row.extended())
                .update();
    }

    public record ExtensionRow(UUID id, UUID reservationId, UUID attemptId, OffsetDateTime effectiveExpiresAt,
            OffsetDateTime evaluatedAt, Boolean extended) {}
}
