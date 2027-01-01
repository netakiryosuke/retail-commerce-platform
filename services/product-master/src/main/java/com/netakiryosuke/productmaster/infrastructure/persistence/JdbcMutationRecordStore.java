package com.netakiryosuke.productmaster.infrastructure.persistence;

import com.netakiryosuke.productmaster.application.port.MutationRecordStore;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation = Propagation.MANDATORY, isolation = Isolation.READ_COMMITTED)
public class JdbcMutationRecordStore implements MutationRecordStore {
    private final JdbcClient jdbcClient;

    public JdbcMutationRecordStore(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public boolean tryInsert(IdempotencyRecord record) {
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
                .param("expiresAt", toPostgresTimestamp(record.expiresAt()))
                .update();
        if (insertedRows != 0 && insertedRows != 1) {
            throw new IllegalStateException("Unexpected mutation insert row count");
        }
        return insertedRows == 1;
    }

    @Override
    public Optional<IdempotencyRecord> lookupForUpdate(MutationScope scope) {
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
        int updatedRows = bindScope(jdbcClient.sql("""
                UPDATE product_master.idempotency_records
                SET expires_at = :expiresAt
                WHERE actor_scope_hash = :actorScopeHash
                  AND operation = :operation
                  AND key_hash = :keyHash
                """), scope)
                .param("expiresAt", toPostgresTimestamp(expiresAt))
                .update();
        if (updatedRows != 1) {
            throw new IllegalStateException("Unexpected mutation expiry row count");
        }
    }

    @Override
    public void append(MasterAudit audit) {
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
                .param("resourceType", audit.resourceType().name())
                .param("resourceId", audit.resourceId())
                .param("version", audit.version())
                .param("actorRef", audit.actorRef())
                .param("action", audit.action().name())
                .param("reasonCode", audit.reasonCode())
                .param("occurredAt", toPostgresTimestamp(audit.occurredAt()))
                .update();
        if (insertedRows != 1) {
            throw new IllegalStateException("Unexpected audit insert row count");
        }
    }

    private static OffsetDateTime toPostgresTimestamp(Instant instant) {
        if (instant.getNano() % 1000 != 0) {
            throw new IllegalArgumentException("Timestamp must have microsecond precision");
        }
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static JdbcClient.StatementSpec bindScope(JdbcClient.StatementSpec statement, MutationScope scope) {
        return statement
                .param("actorScopeHash", scope.actorScopeHash())
                .param("operation", scope.operation().storedValue())
                .param("keyHash", scope.keyHash());
    }

    private static IdempotencyRecord mapRecord(ResultSet resultSet, int rowNumber) throws SQLException {
        if (!Objects.equals(resultSet.getString("status"), "SUCCEEDED")) {
            throw new IllegalStateException("Invalid stored mutation status");
        }
        return new IdempotencyRecord(new MutationScope(resultSet.getString("actor_scope_hash"),
                Operation.fromStoredValue(resultSet.getString("operation")), resultSet.getString("key_hash")),
                resultSet.getString("request_digest"), resultSet.getString("digest_key_version"),
                resultSet.getObject("result_id", UUID.class),
                resultSet.getObject("expires_at", OffsetDateTime.class).toInstant());
    }
}
