package com.netakiryosuke.point.infrastructure.dao;

import com.netakiryosuke.point.infrastructure.dto.PointAccountRow;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPointAccountDao {
    private final JdbcClient jdbcClient;

    public JdbcPointAccountDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public List<PointAccountRow> selectById(UUID memberId) {
        return jdbcClient.sql("""
                WITH related_rows AS (
                    SELECT point_validity_periods.epoch,
                           CAST(NULL AS UUID) AS reservation_id
                    FROM point.point_validity_periods
                    WHERE point_validity_periods.member_id = :memberId
                    UNION ALL
                    SELECT CAST(NULL AS BIGINT) AS epoch,
                           point_reservations.id AS reservation_id
                    FROM point.point_reservations
                    WHERE point_reservations.member_id = :memberId
                ), earned AS (
                    SELECT point_transactions.epoch,
                           point_transactions.occurred_at,
                           point_transactions.balance_delta,
                           point_operations.kind AS operation_kind,
                           point_operations.account_version_after,
                           point_operations.completed_at,
                           MIN(point_transactions.occurred_at) OVER (
                               PARTITION BY point_transactions.epoch
                           ) AS opened_at,
                           ROW_NUMBER() OVER (
                               PARTITION BY point_transactions.epoch
                               ORDER BY point_operations.account_version_after,
                                        point_transactions.sequence
                           ) AS earn_order
                    FROM point.point_transactions
                    INNER JOIN point.point_operations
                        ON point_operations.operation_key = point_transactions.operation_key
                        AND point_operations.account_member_id = point_transactions.member_id
                    WHERE point_transactions.member_id = :memberId
                        AND point_transactions.kind = 'EARN'
                )
                SELECT point_accounts.member_id,
                       point_accounts.balance,
                       point_accounts.reserved,
                       point_accounts.available_principal,
                       point_accounts.realized_debt,
                       point_accounts.state,
                       point_accounts.version,
                       point_accounts.current_epoch,
                       EXISTS (
                           SELECT point_operations.operation_key
                           FROM point.point_operations
                           WHERE point_operations.account_member_id = :memberId
                               AND point_operations.account_version_after IS NOT NULL
                               AND point_operations.kind NOT IN ('OrderShipped', 'ReturnRefunded', 'reserve')
                       ) OR EXISTS (
                           SELECT point_transactions.id
                           FROM point.point_transactions
                           WHERE point_transactions.member_id = :memberId
                               AND point_transactions.kind NOT IN ('EARN', 'REVOKE', 'EXPIRE', 'RESERVE')
                       ) AS unsupported_movement,
                       point_validity_periods.epoch AS period_epoch,
                       point_validity_periods.last_earned_on,
                       point_validity_periods.valid_through,
                       point_validity_periods.closed_at,
                       earned.opened_at,
                       earned.occurred_at AS first_earned_at,
                       earned.balance_delta AS first_earned_points,
                       earned.operation_kind AS first_earn_operation_kind,
                       earned.account_version_after AS first_earn_version,
                       earned.completed_at AS first_earn_completed_at,
                       point_reservations.id AS reservation_id,
                       point_reservations.member_id AS reservation_member_id,
                       point_reservations.reservation_key,
                       point_reservations.checkout_id,
                       point_reservations.attempt_id,
                       point_reservations.order_id,
                       point_reservations.amount,
                       point_reservations.protected_principal,
                       point_reservations.reserved_at,
                       point_reservations.epoch AS reservation_epoch,
                       point_reservations.state AS reservation_state,
                       point_reservations.version AS reservation_version
                FROM point.point_accounts
                LEFT JOIN related_rows ON TRUE
                LEFT JOIN point.point_validity_periods
                    ON point_validity_periods.member_id = point_accounts.member_id
                    AND point_validity_periods.epoch = related_rows.epoch
                LEFT JOIN earned ON earned.epoch = point_validity_periods.epoch
                    AND earned.earn_order = 1
                LEFT JOIN point.point_reservations ON point_reservations.id = related_rows.reservation_id
                    AND point_reservations.member_id = point_accounts.member_id
                WHERE point_accounts.member_id = :memberId
                ORDER BY point_validity_periods.epoch,
                         point_reservations.reserved_at,
                         point_reservations.id
                """)
                .param("memberId", memberId)
                .query((row, rowNumber) -> new PointAccountRow(
                        row.getObject("member_id", UUID.class),
                        row.getLong("balance"),
                        row.getLong("reserved"),
                        row.getLong("available_principal"),
                        row.getLong("realized_debt"),
                        row.getString("state"),
                        row.getLong("version"),
                        row.getObject("current_epoch", Long.class),
                        row.getBoolean("unsupported_movement"),
                        row.getObject("period_epoch", Long.class),
                        row.getObject("last_earned_on", LocalDate.class),
                        row.getObject("valid_through", LocalDate.class),
                        row.getObject("closed_at", OffsetDateTime.class),
                        row.getObject("opened_at", OffsetDateTime.class),
                        row.getObject("first_earned_at", OffsetDateTime.class),
                        row.getLong("first_earned_points"),
                        row.getString("first_earn_operation_kind"),
                        row.getObject("first_earn_version", Long.class),
                        row.getObject("first_earn_completed_at", OffsetDateTime.class),
                        row.getObject("reservation_id", UUID.class),
                        row.getObject("reservation_member_id", UUID.class),
                        row.getString("reservation_key"),
                        row.getObject("checkout_id", UUID.class),
                        row.getObject("attempt_id", UUID.class),
                        row.getObject("order_id", UUID.class),
                        row.getLong("amount"),
                        row.getLong("protected_principal"),
                        row.getObject("reserved_at", OffsetDateTime.class),
                        row.getLong("reservation_epoch"),
                        row.getString("reservation_state"),
                        row.getLong("reservation_version")))
                .list();
    }
}
