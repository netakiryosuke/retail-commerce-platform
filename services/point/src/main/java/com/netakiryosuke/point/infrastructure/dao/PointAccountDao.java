package com.netakiryosuke.point.infrastructure.dao;

import com.netakiryosuke.point.infrastructure.dto.PointAccountHistoryRow;
import com.netakiryosuke.point.infrastructure.dto.PointAccountRow;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PointAccountDao {
    private final JdbcClient jdbcClient;

    public PointAccountDao(JdbcClient jdbcClient) {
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
                        AND (point_transactions.kind = 'EARN' OR (
                            point_transactions.kind = 'ADJUST' AND point_operations.kind = 'adjust'
                            AND point_operations.adjustment_kind = 'NEW_EARN'))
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
                               AND point_operations.kind NOT IN ('OrderShipped', 'ReturnRefunded', 'reserve', 'OrderAccepted', 'release', 'OrderCancelled', 'adjust')
                       ) OR EXISTS (
                           SELECT point_transactions.id
                           FROM point.point_transactions
                           WHERE point_transactions.member_id = :memberId
                               AND point_transactions.kind NOT IN ('EARN', 'REVOKE', 'EXPIRE', 'RESERVE', 'RELEASE', 'ADJUST')
                       ) OR EXISTS (
                           SELECT point_transactions.id
                           FROM point.point_transactions
                           INNER JOIN point.point_operations ON point_operations.operation_key = point_transactions.operation_key
                           WHERE point_transactions.member_id = :memberId AND (
                               (point_transactions.kind = 'ADJUST' AND (
                                   point_operations.kind <> 'adjust'
                                   OR point_operations.adjustment_kind IS NULL
                                   OR point_transactions.balance_delta = 0
                                   OR (point_operations.adjustment_kind = 'NEW_EARN' AND point_transactions.balance_delta < 0)
                                   OR point_operations.operation_occurred_at IS DISTINCT FROM point_transactions.occurred_at
                                   OR point_operations.result_ref <> CAST(point_transactions.id AS VARCHAR(36))))
                               OR (point_operations.kind = 'adjust' AND point_transactions.kind NOT IN ('ADJUST', 'EXPIRE'))
                               OR (point_operations.kind <> 'OrderShipped' AND point_transactions.kind = 'EARN'))
                       ) OR EXISTS (
                           SELECT point_operations.operation_key
                           FROM point.point_operations
                           WHERE point_operations.account_member_id = :memberId
                               AND point_operations.account_version_after IS NOT NULL
                               AND point_operations.kind = 'adjust'
                               AND NOT EXISTS (
                                   SELECT point_transactions.id FROM point.point_transactions
                                   WHERE point_transactions.operation_key = point_operations.operation_key
                                       AND point_transactions.member_id = :memberId
                                       AND point_transactions.kind = 'ADJUST'
                               )
                       ) OR EXISTS (
                           SELECT point_reservations.id
                           FROM point.point_reservations
                           WHERE point_reservations.member_id = :memberId
                               AND point_reservations.order_id IS NOT NULL
                               AND NOT EXISTS (
                                   SELECT point_operations.operation_key
                                   FROM point.point_operations
                                   WHERE point_operations.account_member_id = :memberId
                                       AND point_operations.account_version_after IS NOT NULL
                                       AND point_operations.target_reservation_id = point_reservations.id
                                       AND ((point_operations.kind IN ('OrderAccepted', 'OrderCancelled')
                                               AND point_operations.order_id = point_reservations.order_id)
                                           OR (point_operations.kind = 'release'
                                               AND point_operations.target_order_id = point_reservations.order_id))
                               )
                       ) OR EXISTS (
                           SELECT point_reservations.id
                           FROM point.point_reservations
                           WHERE point_reservations.member_id = :memberId
                               AND point_reservations.state = 'RELEASED'
                               AND NOT EXISTS (
                                   SELECT point_operations.operation_key
                                   FROM point.point_operations
                                   WHERE point_operations.account_member_id = :memberId
                                       AND point_operations.account_version_after IS NOT NULL
                                       AND point_operations.target_reservation_id = point_reservations.id
                                       AND point_operations.kind IN ('release', 'OrderCancelled')
                               )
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
                .query(PointAccountRow.class)
                .list();
    }

    public Optional<UUID> lockById(UUID memberId) {
        return jdbcClient.sql("""
                SELECT member_id
                FROM point.point_accounts
                WHERE member_id = :memberId
                FOR UPDATE
                """)
                .param("memberId", memberId)
                .query(UUID.class)
                .optional();
    }

    public List<PointAccountHistoryRow> selectHistoryById(UUID memberId) {
        return jdbcClient.sql("""
                SELECT point_accounts.member_id,
                       point_accounts.balance,
                       point_accounts.reserved,
                       point_accounts.available_principal,
                       point_accounts.realized_debt,
                       point_accounts.state,
                       point_accounts.version,
                       point_accounts.current_epoch,
                       (SELECT COUNT(*) FROM point.point_operations
                        WHERE point_operations.account_member_id = :memberId
                            AND point_operations.account_version_after IS NOT NULL) AS operation_count,
                       (SELECT COUNT(*) FROM point.point_validity_periods WHERE point_validity_periods.member_id = :memberId) AS period_count,
                       (SELECT COUNT(*) FROM point.point_reservations WHERE point_reservations.member_id = :memberId) AS reservation_count,
                       (SELECT COUNT(*) FROM point.point_reservation_principal_changes
                        INNER JOIN point.point_reservations
                            ON point_reservations.id = point_reservation_principal_changes.reservation_id
                        INNER JOIN point.point_transactions
                            ON point_transactions.id = point_reservation_principal_changes.transaction_id
                        WHERE point_reservations.member_id = :memberId
                            AND point_transactions.member_id <> :memberId) AS foreign_change_count,
                       point_transactions.id AS transaction_id,
                       point_operations.operation_key,
                       point_transactions.sequence,
                       point_transactions.kind AS transaction_kind,
                       point_transactions.balance_delta,
                       point_transactions.reserved_delta,
                       point_transactions.available_principal_delta,
                       point_transactions.realized_debt_delta,
                       point_transactions.resulting_balance,
                       point_transactions.resulting_reserved,
                       point_transactions.epoch AS transaction_epoch,
                       point_transactions.occurred_at,
                       point_operations.kind AS operation_kind,
                       point_operations.account_version_before,
                       point_operations.account_version_after,
                       point_operations.completed_at,
                       point_validity_periods.epoch AS period_epoch,
                       point_validity_periods.last_earned_on,
                       point_validity_periods.valid_through,
                       point_validity_periods.closed_at,
                       point_reservation_principal_changes.reservation_id AS changed_reservation_id,
                       point_reservation_principal_changes.principal_delta,
                       point_reservation_principal_changes.resulting_principal,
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
                       point_reservations.version AS reservation_version,
                       point_operations.operation_occurred_at,
                       point_operations.target_reservation_id,
                       point_operations.order_id AS operation_order_id,
                       point_operations.order_sequence,
                       point_operations.release_mode,
                       point_operations.target_order_id,
                       point_operations.adjustment_kind,
                       point_operations.result_ref,
                       point_transactions.actor_ref,
                       point_transactions.reason
                FROM point.point_accounts
                LEFT JOIN point.point_operations ON point_operations.account_member_id = point_accounts.member_id
                    AND (point_operations.account_version_after IS NOT NULL OR EXISTS (
                        SELECT point_transactions.id FROM point.point_transactions
                        WHERE point_transactions.operation_key = point_operations.operation_key
                    ))
                LEFT JOIN point.point_transactions ON point_transactions.member_id = point_accounts.member_id
                    AND point_transactions.operation_key = point_operations.operation_key
                LEFT JOIN point.point_validity_periods ON point_validity_periods.member_id = point_accounts.member_id
                    AND point_validity_periods.epoch = point_transactions.epoch
                LEFT JOIN point.point_reservation_principal_changes
                    ON point_reservation_principal_changes.transaction_id = point_transactions.id
                LEFT JOIN point.point_reservations
                    ON point_reservations.id = point_reservation_principal_changes.reservation_id
                WHERE point_accounts.member_id = :memberId
                ORDER BY point_operations.account_version_after,
                         point_transactions.sequence,
                         point_transactions.id,
                         point_reservation_principal_changes.reservation_id
                """)
                .param("memberId", memberId)
                .query(PointAccountHistoryRow.class)
                .list();
    }
}
