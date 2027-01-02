package com.netakiryosuke.point.infrastructure.dao;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PointTransactionDao {
    private final JdbcClient jdbcClient;

    public PointTransactionDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<PointTransactionRow> selectById(UUID pointTransactionId) {
        return jdbcClient.sql("""
                SELECT point_transactions.id,
                       point_transactions.member_id,
                       point_transactions.kind,
                       point_transactions.balance_delta,
                       point_transactions.reserved_delta,
                       point_transactions.available_principal_delta,
                       point_transactions.realized_debt_delta,
                       point_transactions.resulting_balance,
                       point_transactions.resulting_reserved,
                       point_transactions.epoch,
                       point_transactions.occurred_at,
                       first_transaction.id AS operation_ref,
                       point_transactions.sequence,
                       point_transactions.actor_ref,
                       point_transactions.reason AS reason_code
                FROM point.point_transactions
                LEFT JOIN point.point_transactions AS first_transaction
                    ON first_transaction.operation_key = point_transactions.operation_key
                    AND first_transaction.member_id = point_transactions.member_id
                    AND first_transaction.sequence = 1
                WHERE point_transactions.id = :pointTransactionId
                """)
                .param("pointTransactionId", pointTransactionId)
                .query(PointTransactionRow.class)
                .optional();
    }

    public record PointTransactionRow(UUID id, UUID memberId, String kind, long balanceDelta,
            long reservedDelta, long availablePrincipalDelta, long realizedDebtDelta, long resultingBalance,
            long resultingReserved, Long epoch, OffsetDateTime occurredAt, UUID operationRef,
            int sequence, String actorRef, String reasonCode) {
        @Override
        public String toString() {
            return "PointTransactionRow[redacted]";
        }
    }
}
