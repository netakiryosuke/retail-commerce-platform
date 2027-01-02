package com.netakiryosuke.point.infrastructure.dao;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointLedgerDelta;
import com.netakiryosuke.point.domain.entity.PointMutationRecord;
import com.netakiryosuke.point.domain.entity.PointReservation;
import com.netakiryosuke.point.domain.entity.PointValidityPeriod;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PointMutationDao {
    private final JdbcClient jdbcClient;

    public PointMutationDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public void insertAccount(PointAccount account) {
        JdbcClient.StatementSpec insert = jdbcClient.sql("""
                INSERT INTO point.point_accounts
                    (member_id, balance, available_principal, realized_debt, reserved, state, version, current_epoch)
                VALUES (:memberId, :balance, :principal, :debt, :reserved, :state, :version, :epoch)
                """);
        int insertedRows = accountParameters(insert, account)
                .update();
        requireOneRow(insertedRows);
    }

    public void updateAccount(PointAccount account, long expectedVersion) {
        JdbcClient.StatementSpec update = jdbcClient.sql("""
                UPDATE point.point_accounts SET balance = :balance, available_principal = :principal,
                    realized_debt = :debt, reserved = :reserved, state = :state, version = :version,
                    current_epoch = :epoch
                WHERE member_id = :memberId AND version = :expectedVersion
                """);
        int updatedRows = accountParameters(update, account)
                .param("expectedVersion", expectedVersion)
                .update();
        requireOneRow(updatedRows);
    }

    public void insertOperation(PointMutationRecord record) {
        int insertedRows = jdbcClient.sql("""
                INSERT INTO point.point_operations
                    (operation_key, member_id, account_member_id, account_version_before, account_version_after,
                     kind, business_key, order_id, order_sequence, input_hash, result_ref, completed_at,
                     operation_occurred_at, target_reservation_id, release_mode, target_order_id, adjustment_kind)
                VALUES (:operationKey, :memberId, :accountMemberId, :accountVersionBefore, :accountVersionAfter,
                        :kind, :businessKey, :orderId, :orderSequence, :inputHash, :resultRef, :completedAt,
                        :operationOccurredAt, :targetReservationId, :releaseMode, :targetOrderId, :adjustmentKind)
                """)
                .param("operationKey", record.operationKey())
                .param("memberId", record.mutation().account().memberId())
                .param("accountMemberId", record.mutation().account().memberId())
                .param("accountVersionBefore", record.mutation().before().version())
                .param("accountVersionAfter", record.mutation().account().version())
                .param("kind", record.kind().eventName())
                .param("businessKey", record.businessKey(), Types.VARCHAR)
                .param("orderId", record.orderId(), Types.OTHER)
                .param("orderSequence", record.orderSequence(), Types.BIGINT)
                .param("inputHash", record.inputHash())
                .param("resultRef", record.resultRef())
                .param("completedAt", timestamp(record.completedAt()))
                .param("operationOccurredAt", timestamp(record.operationOccurredAt()))
                .param("targetReservationId", record.targetReservationId(), Types.OTHER)
                .param("releaseMode", record.releaseMode() == null ? null : record.releaseMode().name(), Types.VARCHAR)
                .param("targetOrderId", record.targetOrderId(), Types.OTHER)
                .param("adjustmentKind", record.mutation().adjustmentKind() == null ? null : record.mutation().adjustmentKind().name(), Types.VARCHAR)
                .update();
        requireOneRow(insertedRows);
    }

    public void insertPeriod(UUID memberId, PointValidityPeriod period) {
        JdbcClient.StatementSpec insert = jdbcClient.sql("""
                INSERT INTO point.point_validity_periods
                    (member_id, epoch, last_earned_on, valid_through, closed_at)
                VALUES (:memberId, :epoch, :lastEarnedOn, :validThrough, :closedAt)
                """);
        int insertedRows = periodParameters(insert, memberId, period)
                .update();
        requireOneRow(insertedRows);
    }

    public void updatePeriod(UUID memberId, PointValidityPeriod period) {
        JdbcClient.StatementSpec update = jdbcClient.sql("""
                UPDATE point.point_validity_periods
                SET last_earned_on = :lastEarnedOn, valid_through = :validThrough, closed_at = :closedAt
                WHERE member_id = :memberId AND epoch = :epoch AND closed_at IS NULL
                """);
        int updatedRows = periodParameters(update, memberId, period)
                .update();
        requireOneRow(updatedRows);
    }

    public void insertTransaction(PointMutationRecord record, int index) {
        PointLedgerDelta entry = record.mutation().ledger().get(index);
        int insertedRows = jdbcClient.sql("""
                INSERT INTO point.point_transactions
                    (id, member_id, operation_key, sequence, kind, balance_delta, reserved_delta,
                     available_principal_delta, realized_debt_delta, resulting_balance, resulting_reserved,
                     epoch, occurred_at, actor_ref, reason)
                VALUES (:id, :memberId, :operationKey, :sequence, :kind, :balanceDelta, :reservedDelta,
                        :principalDelta, :debtDelta, :resultingBalance, :resultingReserved, :epoch, :occurredAt, :actorRef, :reason)
                """)
                .param("id", record.transactionIds().get(index))
                .param("memberId", record.mutation().account().memberId())
                .param("operationKey", record.operationKey())
                .param("sequence", index + 1)
                .param("kind", entry.kind().name())
                .param("balanceDelta", entry.balanceDelta())
                .param("reservedDelta", entry.reservedDelta())
                .param("principalDelta", entry.availablePrincipalDelta())
                .param("debtDelta", entry.realizedDebtDelta())
                .param("resultingBalance", entry.resultingBalance())
                .param("resultingReserved", entry.resultingReserved())
                .param("epoch", entry.epoch(), Types.BIGINT)
                .param("occurredAt", timestamp(entry.occurredAt()))
                .param("actorRef", record.actorRef())
                .param("reason", record.reason())
                .update();
        requireOneRow(insertedRows);
    }

    public void insertReservation(PointReservation reservation) {
        int insertedRows = jdbcClient.sql("""
                INSERT INTO point.point_reservations
                    (id, member_id, reservation_key, checkout_id, attempt_id, order_id, amount,
                     protected_principal, reserved_at, epoch, state, version)
                VALUES (:id, :memberId, :reservationKey, :checkoutId, :attemptId, :orderId, :amount,
                        :principal, :reservedAt, :epoch, :state, :version)
                """)
                .param("id", reservation.id())
                .param("memberId", reservation.memberId())
                .param("reservationKey", reservation.reservationKey())
                .param("checkoutId", reservation.checkoutId())
                .param("attemptId", reservation.attemptId())
                .param("orderId", reservation.orderId(), Types.OTHER)
                .param("amount", reservation.amount())
                .param("principal", reservation.protectedPrincipal())
                .param("reservedAt", timestamp(reservation.reservedAt()))
                .param("epoch", reservation.epoch())
                .param("state", reservation.state().name())
                .param("version", reservation.version())
                .update();
        requireOneRow(insertedRows);
    }

    public void updateReservationPrincipal(PointReservation reservation, long expectedVersion) {
        int updatedRows = jdbcClient.sql("""
                UPDATE point.point_reservations
                SET protected_principal = :principal, version = :version
                WHERE id = :id AND member_id = :memberId AND version = :expectedVersion
                    AND state = 'HELD' AND order_id IS NOT DISTINCT FROM :orderId
                """)
                .param("orderId", reservation.orderId(), Types.OTHER)
                .param("principal", reservation.protectedPrincipal())
                .param("version", reservation.version())
                .param("id", reservation.id())
                .param("memberId", reservation.memberId())
                .param("expectedVersion", expectedVersion)
                .update();
        requireOneRow(updatedRows);
    }

    public void releaseReservation(PointReservation reservation, UUID previousOrderId, long expectedVersion) {
        int updatedRows = jdbcClient.sql("""
                UPDATE point.point_reservations
                SET state = 'RELEASED', protected_principal = 0, order_id = :orderId, version = :version
                WHERE id = :id AND member_id = :memberId AND version = :expectedVersion
                    AND state = 'HELD' AND order_id IS NOT DISTINCT FROM :previousOrderId
                """)
                .param("orderId", reservation.orderId(), Types.OTHER)
                .param("version", reservation.version())
                .param("id", reservation.id())
                .param("memberId", reservation.memberId())
                .param("expectedVersion", expectedVersion)
                .param("previousOrderId", previousOrderId, Types.OTHER)
                .update();
        requireOneRow(updatedRows);
    }

    public void bindReservationOrder(PointReservation reservation, long expectedVersion) {
        int updatedRows = jdbcClient.sql("""
                UPDATE point.point_reservations
                SET order_id = :orderId, version = :version
                WHERE id = :id AND member_id = :memberId AND version = :expectedVersion
                    AND state = 'HELD' AND order_id IS NULL
                """)
                .param("orderId", reservation.orderId())
                .param("version", reservation.version())
                .param("id", reservation.id())
                .param("memberId", reservation.memberId())
                .param("expectedVersion", expectedVersion)
                .update();
        requireOneRow(updatedRows);
    }

    public void insertPrincipalChange(UUID transactionId, PointLedgerDelta.PrincipalChange change) {
        int insertedRows = jdbcClient.sql("""
                INSERT INTO point.point_reservation_principal_changes
                    (transaction_id, reservation_id, principal_delta, resulting_principal)
                VALUES (:transactionId, :reservationId, :principalDelta, :resultingPrincipal)
                """)
                .param("transactionId", transactionId)
                .param("reservationId", change.reservationId())
                .param("principalDelta", change.principalDelta())
                .param("resultingPrincipal", change.resultingPrincipal())
                .update();
        requireOneRow(insertedRows);
    }

    private static JdbcClient.StatementSpec accountParameters(JdbcClient.StatementSpec statement, PointAccount account) {
        return statement.param("memberId", account.memberId())
                .param("balance", account.balance())
                .param("principal", account.availablePrincipal())
                .param("debt", account.realizedDebt())
                .param("reserved", account.reserved())
                .param("state", account.state().name())
                .param("version", account.version())
                .param("epoch", account.currentEpoch(), Types.BIGINT);
    }

    private static JdbcClient.StatementSpec periodParameters(JdbcClient.StatementSpec statement, UUID memberId,
            PointValidityPeriod period) {
        return statement.param("memberId", memberId)
                .param("epoch", period.epoch())
                .param("lastEarnedOn", period.lastEarnedOn())
                .param("validThrough", period.validThrough())
                .param("closedAt", period.closedAt() == null ? null : timestamp(period.closedAt()), Types.TIMESTAMP_WITH_TIMEZONE);
    }

    private static OffsetDateTime timestamp(Instant instant) {
        if (instant.getNano() % 1000 != 0) {
            throw new IllegalArgumentException("Point timestamp exceeds PostgreSQL precision");
        }
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static void requireOneRow(int affectedRows) {
        if (affectedRows != 1) {
            throw new IllegalStateException("Unexpected point persistence row count");
        }
    }
}
