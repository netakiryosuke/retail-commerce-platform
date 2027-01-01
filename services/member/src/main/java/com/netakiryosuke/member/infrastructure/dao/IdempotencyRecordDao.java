package com.netakiryosuke.member.infrastructure.dao;

import com.netakiryosuke.member.domain.entity.IdempotencyRecord;
import com.netakiryosuke.member.domain.valueobject.IdempotencyRecordKey;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class IdempotencyRecordDao {
    private final JdbcClient jdbcClient;

    public IdempotencyRecordDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<IdempotencyRecord> selectById(IdempotencyRecordKey key) {
        return jdbcClient.sql("""
                SELECT actor_scope_hash, operation, key_hash, request_digest, hash_key_version,
                       member_id, result_ref, result_version, status, expires_at
                FROM public.idempotency_records
                WHERE actor_scope_hash = :actorScopeHash AND operation = :operation AND key_hash = :keyHash
                """)
                .param("actorScopeHash", key.actorScopeHash()).param("operation", key.operation().name())
                .param("keyHash", key.keyHash())
                .query((resultSet, rowNumber) -> new IdempotencyRecord(
                        new IdempotencyRecordKey(resultSet.getString("actor_scope_hash"),
                                operation(resultSet.getString("operation")), resultSet.getString("key_hash")),
                        resultSet.getString("request_digest"), resultSet.getString("hash_key_version"),
                        resultSet.getObject("member_id", UUID.class), resultSet.getObject("result_ref", UUID.class),
                        resultSet.getLong("result_version"), status(resultSet.getString("status")),
                        resultSet.getObject("expires_at", OffsetDateTime.class).toInstant())).optional();
    }

    public void insert(IdempotencyRecord record) {
        int rows = jdbcClient.sql("""
                INSERT INTO public.idempotency_records
                    (actor_scope_hash, operation, key_hash, request_digest, hash_key_version,
                     member_id, result_ref, result_version, status, expires_at)
                SELECT :actorScopeHash, :operation, :keyHash, :requestDigest, :hashKeyVersion,
                       :memberId, :resultRef, :resultVersion, :status, :expiresAt
                FROM public.members
                WHERE id = :memberId AND version = :resultVersion
                ON CONFLICT (actor_scope_hash, operation, key_hash) DO NOTHING
                """)
                .param("actorScopeHash", record.key().actorScopeHash()).param("operation", record.key().operation().name())
                .param("keyHash", record.key().keyHash()).param("requestDigest", record.requestDigest())
                .param("hashKeyVersion", record.hashKeyVersion()).param("memberId", record.memberId())
                .param("resultRef", record.resultRef()).param("resultVersion", record.resultVersion())
                .param("status", record.status().name())
                .param("expiresAt", OffsetDateTime.ofInstant(record.expiresAt(), ZoneOffset.UTC)).update();
        if (rows != 1) {
            throw new IllegalStateException("冪等結果を新規記録できません");
        }
    }

    private static IdempotencyRecordKey.Operation operation(String value) {
        return switch (value) {
            case "REGISTER" -> IdempotencyRecordKey.Operation.REGISTER;
            case "PROMOTE" -> IdempotencyRecordKey.Operation.PROMOTE;
            case "UPDATE" -> IdempotencyRecordKey.Operation.UPDATE;
            case null, default -> throw new IllegalStateException("冪等操作区分が不正です");
        };
    }

    private static IdempotencyRecord.Status status(String value) {
        if (!Objects.equals(value, "SUCCEEDED")) {
            throw new IllegalStateException("冪等結果状態が不正です");
        }
        return IdempotencyRecord.Status.SUCCEEDED;
    }
}
