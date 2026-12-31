package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointLedgerDelta;
import com.netakiryosuke.point.domain.entity.PointMutationRecord;
import com.netakiryosuke.point.domain.entity.PointValidityPeriod;
import com.netakiryosuke.point.domain.repository.PointMutationRepository;
import com.netakiryosuke.point.domain.valueobject.PointOperationKind;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPointMutationRepository implements PointMutationRepository {
    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final JdbcPointAccountRepository accountRepository;

    public JdbcPointMutationRepository(NamedParameterJdbcTemplate jdbcTemplate, JdbcPointAccountRepository accountRepository) {
        if (jdbcTemplate.getJdbcTemplate().getDataSource() != accountRepository.dataSource()) {
            throw new IllegalArgumentException("Point repositories must share the same DataSource");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.accountRepository = accountRepository;
    }

    @Override
    public PointMutationRecord save(PointMutationRecord pointMutationRecord) {
        return accountRepository.inWriteTransaction(() -> persist(pointMutationRecord));
    }

    private PointMutationRecord persist(PointMutationRecord pointMutationRecord) {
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
        int insertedRows = jdbcTemplate.update("""
                INSERT INTO point.point_accounts
                    (member_id, balance, available_principal, realized_debt, reserved, state, version, current_epoch)
                VALUES (:memberId, :balance, :principal, :debt, :reserved, :state, :version, :epoch)
                """, accountParameters(account));
        requireOneRow(insertedRows);
    }

    private void updateAccount(PointAccount account, long expectedVersion) {
        int updatedRows = jdbcTemplate.update("""
                UPDATE point.point_accounts SET balance = :balance, available_principal = :principal,
                    realized_debt = :debt, reserved = :reserved, state = :state, version = :version,
                    current_epoch = :epoch
                WHERE member_id = :memberId AND version = :expectedVersion
                """, accountParameters(account).addValue("expectedVersion", expectedVersion));
        requireOneRow(updatedRows);
    }

    private void insertOperation(PointMutationRecord record) {
        int insertedRows = jdbcTemplate.update("""
                INSERT INTO point.point_operations
                    (operation_key, member_id, kind, business_key, order_id, order_sequence, input_hash, result_ref, completed_at)
                VALUES (:operationKey, :memberId, :kind, :businessKey, :orderId, :orderSequence, :inputHash, :resultRef, :completedAt)
                """, new MapSqlParameterSource()
                .addValue("operationKey", record.operationKey())
                .addValue("memberId", record.mutation().account().memberId())
                .addValue("kind", record.kind().eventName())
                .addValue("businessKey", record.businessKey())
                .addValue("orderId", record.orderId())
                .addValue("orderSequence", record.orderSequence())
                .addValue("inputHash", record.inputHash())
                .addValue("resultRef", record.resultRef())
                .addValue("completedAt", timestamp(record.completedAt())));
        requireOneRow(insertedRows);
    }

    private void persistPeriods(PointAccount before, PointAccount after) {
        Map<Long, PointValidityPeriod> previous = new HashMap<>();
        before.validityPeriods().forEach(period -> previous.put(period.epoch(), period));
        for (PointValidityPeriod period : after.validityPeriods()) {
            PointValidityPeriod existing = previous.remove(period.epoch());
            MapSqlParameterSource parameters = periodParameters(after.memberId(), period);
            if (existing == null) {
                int insertedRows = jdbcTemplate.update("""
                        INSERT INTO point.point_validity_periods
                            (member_id, epoch, last_earned_on, valid_through, closed_at)
                        VALUES (:memberId, :epoch, :lastEarnedOn, :validThrough, :closedAt)
                        """, parameters);
                requireOneRow(insertedRows);
            } else if (!existing.equals(period)) {
                int updatedRows = jdbcTemplate.update("""
                        UPDATE point.point_validity_periods
                        SET last_earned_on = :lastEarnedOn, valid_through = :validThrough, closed_at = :closedAt
                        WHERE member_id = :memberId AND epoch = :epoch AND closed_at IS NULL
                        """, parameters);
                requireOneRow(updatedRows);
            }
        }
        if (!previous.isEmpty()) {
            throw new IllegalStateException("Point validity history cannot be removed");
        }
    }

    private void insertTransaction(PointMutationRecord record, int index) {
        PointLedgerDelta entry = record.mutation().ledger().get(index);
        int insertedRows = jdbcTemplate.update("""
                INSERT INTO point.point_transactions
                    (id, member_id, operation_key, sequence, kind, balance_delta, reserved_delta,
                     available_principal_delta, realized_debt_delta, resulting_balance, resulting_reserved,
                     epoch, occurred_at, actor_ref, reason)
                VALUES (:id, :memberId, :operationKey, :sequence, :kind, :balanceDelta, :reservedDelta,
                        :principalDelta, :debtDelta, :resultingBalance, :resultingReserved, :epoch, :occurredAt, :actorRef, :reason)
                """, new MapSqlParameterSource()
                .addValue("id", record.transactionIds().get(index))
                .addValue("memberId", record.mutation().account().memberId())
                .addValue("operationKey", record.operationKey())
                .addValue("sequence", index + 1)
                .addValue("kind", entry.kind().name())
                .addValue("balanceDelta", entry.balanceDelta())
                .addValue("reservedDelta", entry.reservedDelta())
                .addValue("principalDelta", entry.availablePrincipalDelta())
                .addValue("debtDelta", entry.realizedDebtDelta())
                .addValue("resultingBalance", entry.resultingBalance())
                .addValue("resultingReserved", entry.resultingReserved())
                .addValue("epoch", entry.epoch())
                .addValue("occurredAt", timestamp(entry.occurredAt()))
                .addValue("actorRef", record.actorRef())
                .addValue("reason", record.reason()));
        requireOneRow(insertedRows);
    }

    private static MapSqlParameterSource accountParameters(PointAccount account) {
        return new MapSqlParameterSource().addValue("memberId", account.memberId())
                .addValue("balance", account.balance()).addValue("principal", account.availablePrincipal())
                .addValue("debt", account.realizedDebt()).addValue("reserved", account.reserved())
                .addValue("state", account.state().name()).addValue("version", account.version())
                .addValue("epoch", account.currentEpoch());
    }

    private static MapSqlParameterSource periodParameters(UUID memberId, PointValidityPeriod period) {
        return new MapSqlParameterSource().addValue("memberId", memberId).addValue("epoch", period.epoch())
                .addValue("lastEarnedOn", period.lastEarnedOn()).addValue("validThrough", period.validThrough())
                .addValue("closedAt", period.closedAt() == null ? null : timestamp(period.closedAt()));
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
