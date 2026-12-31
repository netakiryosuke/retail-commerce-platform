package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.domain.entity.PspOperation;
import com.netakiryosuke.mockpsp.domain.repository.PspOperationRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class JdbcPspOperationRepository implements PspOperationRepository {
    private final NamedParameterJdbcTemplate jdbcTemplate;

    public JdbcPspOperationRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<PspOperation> find(String merchantId, PspOperationType operation, OperationDigest keyHash) {
        return jdbcTemplate.query("""
                SELECT merchant_id, operation, key_hash, input_hash, result_ref, created_at
                FROM mock_psp.psp_operations
                WHERE merchant_id = :merchantId AND operation = :operation AND key_hash = :keyHash
                """, Map.of("merchantId", merchantId, "operation", operation.name(), "keyHash", keyHash.value()),
                JdbcPspOperationRepository::mapOperation).stream().findFirst();
    }

    @Override
    public void insert(PspOperation operation) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("PSP operation insert requires transaction");
        }
        jdbcTemplate.update("""
                INSERT INTO mock_psp.psp_operations (merchant_id, operation, key_hash, input_hash, result_ref, created_at)
                VALUES (:merchantId, :operation, :keyHash, :inputHash, :resultReference, :createdAt)
                """, Map.of("merchantId", operation.merchantId(), "operation", operation.operation().name(),
                "keyHash", operation.keyHash().value(), "inputHash", operation.inputHash().value(),
                "resultReference", operation.resultId().toString(), "createdAt", timestamp(operation.createdAt())));
    }

    private static PspOperation mapOperation(ResultSet resultSet, int rowNumber) throws SQLException {
        try {
            return new PspOperation(resultSet.getString("merchant_id"),
                    PspOperationType.valueOf(resultSet.getString("operation")),
                    new OperationDigest(resultSet.getString("key_hash")),
                    new OperationDigest(resultSet.getString("input_hash")),
                    UUID.fromString(resultSet.getString("result_ref")),
                    resultSet.getObject("created_at", OffsetDateTime.class).toInstant());
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Stored PSP operation is invalid");
        }
    }

    private static OffsetDateTime timestamp(Instant instant) {
        if (instant.getNano() % 1000 != 0) {
            throw new IllegalArgumentException("PSP operation time is not representable in PostgreSQL");
        }
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
