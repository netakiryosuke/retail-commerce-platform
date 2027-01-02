package com.netakiryosuke.point.infrastructure.dao;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PointTransactionDao {
    private final JdbcClient jdbcClient;

    public PointTransactionDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public PointTransactionPage selectByMemberIdAndOccurredAtAndKind(UUID memberId,
            OffsetDateTime from, OffsetDateTime to, String kind, long offset, int size) {
        return jdbcClient.sql("""
                WITH matching AS (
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
                    WHERE point_transactions.member_id = :memberId
                        AND (CAST(:from AS timestamptz) IS NULL
                            OR point_transactions.occurred_at >= CAST(:from AS timestamptz))
                        AND (CAST(:to AS timestamptz) IS NULL
                            OR point_transactions.occurred_at < CAST(:to AS timestamptz))
                        AND (CAST(:kind AS varchar) IS NULL OR point_transactions.kind = CAST(:kind AS varchar))
                ), totals AS (
                    SELECT COUNT(*) AS total_elements,
                           COUNT(*) FILTER (WHERE operation_ref IS NULL) AS missing_operation_refs
                    FROM matching
                ), page_rows AS (
                    SELECT id,
                           member_id,
                           kind,
                           balance_delta,
                           reserved_delta,
                           available_principal_delta,
                           realized_debt_delta,
                           resulting_balance,
                           resulting_reserved,
                           epoch,
                           occurred_at,
                           operation_ref,
                           sequence,
                           actor_ref,
                           reason_code
                    FROM matching
                    ORDER BY occurred_at DESC, id DESC
                    LIMIT :size OFFSET :offset
                )
                SELECT totals.total_elements,
                       totals.missing_operation_refs,
                       page_rows.id,
                       page_rows.member_id,
                       page_rows.kind,
                       page_rows.balance_delta,
                       page_rows.reserved_delta,
                       page_rows.available_principal_delta,
                       page_rows.realized_debt_delta,
                       page_rows.resulting_balance,
                       page_rows.resulting_reserved,
                       page_rows.epoch,
                       page_rows.occurred_at,
                       page_rows.operation_ref,
                       page_rows.sequence,
                       page_rows.actor_ref,
                       page_rows.reason_code
                FROM totals
                LEFT JOIN page_rows ON TRUE
                ORDER BY page_rows.occurred_at DESC, page_rows.id DESC
                """)
                .param("memberId", memberId)
                .param("from", from)
                .param("to", to)
                .param("kind", kind)
                .param("offset", offset)
                .param("size", size)
                .query((ResultSetExtractor<PointTransactionPage>) resultSet -> {
                    if (!resultSet.next() || resultSet.getLong("missing_operation_refs") != 0) {
                        throw new IllegalStateException("Stored point transaction is invalid");
                    }
                    long total = resultSet.getLong("total_elements");
                    List<PointTransactionRow> rows = new ArrayList<>();
                    do {
                        if (resultSet.getObject("id", UUID.class) != null) {
                            rows.add(map(resultSet, rows.size()));
                        }
                    } while (resultSet.next());
                    return new PointTransactionPage(rows, total);
                });
    }

    public Optional<PointTransactionRow> selectById(UUID pointTransactionId) {
        return selectById(null, pointTransactionId);
    }

    public Optional<PointTransactionRow> selectByMemberIdAndId(UUID memberId, UUID pointTransactionId) {
        if (memberId == null) {
            throw new IllegalArgumentException("Member identity is required");
        }
        return selectById(memberId, pointTransactionId);
    }

    private Optional<PointTransactionRow> selectById(UUID memberId, UUID pointTransactionId) {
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
                    AND (CAST(:memberId AS uuid) IS NULL OR point_transactions.member_id = CAST(:memberId AS uuid))
                """)
                .param("pointTransactionId", pointTransactionId)
                .param("memberId", memberId)
                .query(PointTransactionDao::map)
                .optional();
    }

    private static PointTransactionRow map(ResultSet resultSet, int rowNumber) throws SQLException {
        return new PointTransactionRow(resultSet.getObject("id", UUID.class),
                resultSet.getObject("member_id", UUID.class), resultSet.getString("kind"),
                resultSet.getLong("balance_delta"), resultSet.getLong("reserved_delta"),
                resultSet.getLong("available_principal_delta"), resultSet.getLong("realized_debt_delta"),
                resultSet.getLong("resulting_balance"), resultSet.getLong("resulting_reserved"),
                resultSet.getObject("epoch", Long.class), resultSet.getObject("occurred_at", OffsetDateTime.class),
                resultSet.getObject("operation_ref", UUID.class), resultSet.getInt("sequence"),
                resultSet.getString("actor_ref"), resultSet.getString("reason_code"));
    }

    public record PointTransactionPage(List<PointTransactionRow> rows, long totalElements) {
        public PointTransactionPage {
            rows = List.copyOf(rows);
        }

        @Override
        public String toString() {
            return "PointTransactionPage[redacted]";
        }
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
