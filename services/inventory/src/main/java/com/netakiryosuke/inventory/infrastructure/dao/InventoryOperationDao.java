package com.netakiryosuke.inventory.infrastructure.dao;

import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class InventoryOperationDao {
    private final JdbcClient jdbcClient;

    public InventoryOperationDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public void lock(long lockKey) {
        jdbcClient.sql("SELECT pg_advisory_xact_lock(:lockKey)")
                .param("lockKey", lockKey)
                .query((result, row) -> true)
                .single();
    }

    public Optional<OperationRow> select(String scope, String operation, String keyHash) {
        return jdbcClient.sql("""
                SELECT
                    client_scope,
                    operation,
                    key_hash,
                    input_hash,
                    result_ref,
                    result_status,
                    completed_at
                FROM inventory.inventory_operations
                WHERE client_scope = :scope AND operation = :operation AND key_hash = :keyHash
                """)
                .param("scope", scope)
                .param("operation", operation)
                .param("keyHash", keyHash)
                .query(OperationRow.class)
                .optional();
    }

    public int insert(OperationRow operation) {
        return jdbcClient.sql("""
                INSERT INTO inventory.inventory_operations (
                    client_scope, operation, key_hash, input_hash, result_ref, result_status, completed_at
                ) VALUES (
                    :scope, :operation, :keyHash, :inputHash, :resultRef, :resultStatus, :completedAt
                )
                """)
                .param("scope", operation.clientScope())
                .param("operation", operation.operation())
                .param("keyHash", operation.keyHash())
                .param("inputHash", operation.inputHash())
                .param("resultRef", operation.resultRef())
                .param("resultStatus", operation.resultStatus())
                .param("completedAt", operation.completedAt())
                .update();
    }

    public record OperationRow(String clientScope, String operation, String keyHash, String inputHash,
            String resultRef, String resultStatus, OffsetDateTime completedAt) {}
}
