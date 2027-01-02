package com.netakiryosuke.point.infrastructure.dao;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PointReservationOperationDao {
    private final JdbcClient jdbcClient;

    public PointReservationOperationDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<OperationRow> selectById(String operationKey) {
        return jdbcClient.sql("""
                SELECT operation_key,
                       member_id,
                       kind,
                       input_hash,
                       result_ref,
                       completed_at,
                       target_reservation_id,
                       account_version_after
                FROM point.point_operations
                WHERE operation_key = :operationKey
                """)
                .param("operationKey", operationKey)
                .query(OperationRow.class).optional();
    }

    public record OperationRow(String operationKey, UUID memberId, String kind, String inputHash,
            String resultRef, OffsetDateTime completedAt, UUID targetReservationId, Long accountVersionAfter) {
        @Override
        public String toString() {
            return "OperationRow[redacted]";
        }
    }
}
