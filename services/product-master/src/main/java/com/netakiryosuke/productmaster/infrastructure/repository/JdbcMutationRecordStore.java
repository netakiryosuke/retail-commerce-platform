package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.application.port.MutationRecordStore;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class JdbcMutationRecordStore implements MutationRecordStore {
    private final DataSource dataSource;
    private final JdbcClient jdbcClient;

    public JdbcMutationRecordStore(DataSource dataSource) {
        this.dataSource = dataSource;
        this.jdbcClient = JdbcClient.create(dataSource);
    }

    @Override
    public boolean tryInsert(IdempotencyRecord record) {
        requireReadCommittedTransaction();
        int insertedRows = bindScope(jdbcClient.sql("""
                INSERT INTO product_master.idempotency_records (
                    actor_scope_hash,
                    operation,
                    key_hash,
                    request_digest,
                    digest_key_version,
                    result_id,
                    status,
                    expires_at
                ) VALUES (
                    :actorScopeHash,
                    :operation,
                    :keyHash,
                    :requestDigest,
                    :digestKeyVersion,
                    :resultId,
                    'SUCCEEDED',
                    :expiresAt
                )
                ON CONFLICT (actor_scope_hash, operation, key_hash) DO NOTHING
                """), record.scope())
                .param("requestDigest", record.requestDigest())
                .param("digestKeyVersion", record.digestKeyVersion())
                .param("resultId", record.resultId())
                .param("expiresAt", PostgresTimestamp.from(record.expiresAt()))
                .update();
        if (insertedRows != 0 && insertedRows != 1) {
            throw new IllegalStateException("Unexpected mutation insert row count");
        }
        return insertedRows == 1;
    }

    @Override
    public Optional<IdempotencyRecord> lookupForUpdate(MutationScope scope) {
        requireReadCommittedTransaction();
        return bindScope(jdbcClient.sql("""
                SELECT
                    actor_scope_hash,
                    operation,
                    key_hash,
                    request_digest,
                    digest_key_version,
                    result_id,
                    status,
                    expires_at
                FROM product_master.idempotency_records
                WHERE actor_scope_hash = :actorScopeHash
                  AND operation = :operation
                  AND key_hash = :keyHash
                FOR UPDATE
                """), scope)
                .query(JdbcMutationRecordStore::mapRecord)
                .optional();
    }

    @Override
    public void finalizeExpiry(MutationScope scope, Instant expiresAt) {
        requireReadCommittedTransaction();
        int updatedRows = bindScope(jdbcClient.sql("""
                UPDATE product_master.idempotency_records
                SET expires_at = :expiresAt
                WHERE actor_scope_hash = :actorScopeHash
                  AND operation = :operation
                  AND key_hash = :keyHash
                """), scope)
                .param("expiresAt", PostgresTimestamp.from(expiresAt))
                .update();
        if (updatedRows != 1) {
            throw new IllegalStateException("Unexpected mutation expiry row count");
        }
    }

    @Override
    public void append(MasterAudit audit) {
        requireReadCommittedTransaction();
        int insertedRows = jdbcClient.sql("""
                INSERT INTO product_master.master_audits (
                    id,
                    resource_type,
                    resource_id,
                    version,
                    actor_ref,
                    action,
                    reason_code,
                    occurred_at
                ) VALUES (
                    :auditId,
                    :resourceType,
                    :resourceId,
                    :version,
                    :actorRef,
                    :action,
                    :reasonCode,
                    :occurredAt
                )
                """)
                .param("auditId", audit.id())
                .param("resourceType", audit.resourceType())
                .param("resourceId", audit.resourceId())
                .param("version", audit.version())
                .param("actorRef", audit.actorRef())
                .param("action", audit.action())
                .param("reasonCode", audit.reasonCode())
                .param("occurredAt", PostgresTimestamp.from(audit.occurredAt()))
                .update();
        if (insertedRows != 1) {
            throw new IllegalStateException("Unexpected audit insert row count");
        }
    }

    private void requireReadCommittedTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !(TransactionSynchronizationManager.getResource(dataSource) instanceof ConnectionHolder connectionHolder)) {
            throw new IllegalStateException("Mutation records require an enclosing writable transaction on the same data source");
        }
        try {
            Connection connection = connectionHolder.getConnection();
            if (connection.getAutoCommit() || connection.getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED) {
                throw new IllegalStateException("Mutation records require READ COMMITTED transaction isolation");
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Mutation transaction could not be verified", exception);
        }
    }

    private static JdbcClient.StatementSpec bindScope(JdbcClient.StatementSpec statement, MutationScope scope) {
        return statement
                .param("actorScopeHash", scope.actorScopeHash())
                .param("operation", scope.operation())
                .param("keyHash", scope.keyHash());
    }

    private static IdempotencyRecord mapRecord(ResultSet resultSet, int rowNumber) throws SQLException {
        if (!Objects.equals(resultSet.getString("status"), "SUCCEEDED")) {
            throw new IllegalStateException("Invalid stored mutation status");
        }
        return new IdempotencyRecord(new MutationScope(resultSet.getString("actor_scope_hash"),
                resultSet.getString("operation"), resultSet.getString("key_hash")),
                resultSet.getString("request_digest"), resultSet.getString("digest_key_version"),
                resultSet.getObject("result_id", UUID.class),
                resultSet.getObject("expires_at", OffsetDateTime.class).toInstant());
    }
}
