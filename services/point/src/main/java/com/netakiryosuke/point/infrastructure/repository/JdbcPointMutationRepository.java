package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointLedgerDelta;
import com.netakiryosuke.point.domain.entity.PointMutationRecord;
import com.netakiryosuke.point.domain.entity.PointValidityPeriod;
import com.netakiryosuke.point.domain.repository.PointAccountRepository;
import com.netakiryosuke.point.domain.repository.PointMutationRepository;
import com.netakiryosuke.point.domain.valueobject.PointOperationKind;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcPointMutationRepository implements PointMutationRepository {
    private final JdbcClient jdbcClient;
    private final PointAccountRepository accountRepository;

    public JdbcPointMutationRepository(JdbcClient jdbcClient, PointAccountRepository accountRepository) {
        this.jdbcClient = jdbcClient;
        this.accountRepository = accountRepository;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PointMutationRecord save(PointMutationRecord pointMutationRecord) {
        requireTimestampPrecision(pointMutationRecord);
        PointAccount before = pointMutationRecord.mutation().before();
        PointAccount after = pointMutationRecord.mutation().account();
        Optional<PointAccount> loaded = accountRepository.findByIdForUpdate(before.memberId());
        if (loaded.isEmpty()) {
            if (!before.equals(PointAccount.empty(before.memberId())) || pointMutationRecord.kind() != PointOperationKind.ORDER_SHIPPED) {
                throw new IllegalStateException("Point account not found");
            }
            insertAccount(before);
        } else if (!loaded.orElseThrow().equals(before)) {
            throw new IllegalStateException("Point account snapshot conflict");
        }

        insertOperation(pointMutationRecord);
        persistPeriods(before, after);
        for (int index = 0; index < pointMutationRecord.mutation().ledger().size(); index++) {
            insertTransaction(pointMutationRecord, index);
        }
        updateAccount(after, before.version());
        if (!accountRepository.findById(after.memberId()).orElseThrow().equals(after)) {
            throw new IllegalStateException("Point account persistence differs from mutation");
        }
        return pointMutationRecord;
    }

    private void insertAccount(PointAccount account) {
        JdbcClient.StatementSpec insert = jdbcClient.sql("""
                INSERT INTO point.point_accounts
                    (member_id, balance, available_principal, realized_debt, reserved, state, version, current_epoch)
                VALUES (:memberId, :balance, :principal, :debt, :reserved, :state, :version, :epoch)
                """);
        int insertedRows = accountParameters(insert, account)
                .update();
        requireOneRow(insertedRows);
    }

    private void updateAccount(PointAccount account, long expectedVersion) {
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

    private void insertOperation(PointMutationRecord record) {
        int insertedRows = jdbcClient.sql("""
                INSERT INTO point.point_operations
                    (operation_key, member_id, account_member_id, account_version_before, account_version_after,
                     kind, business_key, order_id, order_sequence, input_hash, result_ref, completed_at)
                VALUES (:operationKey, :memberId, :accountMemberId, :accountVersionBefore, :accountVersionAfter,
                        :kind, :businessKey, :orderId, :orderSequence, :inputHash, :resultRef, :completedAt)
                """)
                .param("operationKey", record.operationKey())
                .param("memberId", record.mutation().account().memberId())
                .param("accountMemberId", record.mutation().account().memberId())
                .param("accountVersionBefore", record.mutation().before().version())
                .param("accountVersionAfter", record.mutation().account().version())
                .param("kind", record.kind().eventName())
                .param("businessKey", record.businessKey())
                .param("orderId", record.orderId())
                .param("orderSequence", record.orderSequence())
                .param("inputHash", record.inputHash())
                .param("resultRef", record.resultRef())
                .param("completedAt", timestamp(record.completedAt()))
                .update();
        requireOneRow(insertedRows);
    }

    private void persistPeriods(PointAccount before, PointAccount after) {
        Map<Long, PointValidityPeriod> previous = new HashMap<>();
        before.validityPeriods().forEach(period -> previous.put(period.epoch(), period));
        for (PointValidityPeriod period : after.validityPeriods()) {
            PointValidityPeriod existing = previous.remove(period.epoch());
            if (existing == null) {
                JdbcClient.StatementSpec insert = jdbcClient.sql("""
                        INSERT INTO point.point_validity_periods
                            (member_id, epoch, last_earned_on, valid_through, closed_at)
                        VALUES (:memberId, :epoch, :lastEarnedOn, :validThrough, :closedAt)
                        """);
                int insertedRows = periodParameters(insert, after.memberId(), period)
                        .update();
                requireOneRow(insertedRows);
            } else if (!existing.equals(period)) {
                JdbcClient.StatementSpec update = jdbcClient.sql("""
                        UPDATE point.point_validity_periods
                        SET last_earned_on = :lastEarnedOn, valid_through = :validThrough, closed_at = :closedAt
                        WHERE member_id = :memberId AND epoch = :epoch AND closed_at IS NULL
                        """);
                int updatedRows = periodParameters(update, after.memberId(), period)
                        .update();
                requireOneRow(updatedRows);
            }
        }
        if (!previous.isEmpty()) {
            throw new IllegalStateException("Point validity history cannot be removed");
        }
    }

    private void insertTransaction(PointMutationRecord record, int index) {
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

    private static void requireTimestampPrecision(PointMutationRecord record) {
        timestamp(record.completedAt());
        record.mutation().ledger().forEach(delta -> timestamp(delta.occurredAt()));
        for (PointValidityPeriod period : record.mutation().account().validityPeriods()) {
            timestamp(period.openedAt());
            if (period.closedAt() != null) {
                timestamp(period.closedAt());
            }
        }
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
