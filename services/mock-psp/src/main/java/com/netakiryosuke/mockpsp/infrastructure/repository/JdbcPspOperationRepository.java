package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.domain.entity.PspOperation;
import com.netakiryosuke.mockpsp.domain.repository.PspOperationRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPspOperationRepository implements PspOperationRepository {
    private final JdbcClient jdbcClient;
    private final DataSource dataSource;

    public JdbcPspOperationRepository(DataSource dataSource) {
        this.dataSource = dataSource;
        this.jdbcClient = JdbcClient.create(dataSource);
    }

    @Override
    public Optional<PspOperation> findByMerchantIdAndOperationAndKeyHash(String merchantId, PspOperationType operation, OperationDigest keyHash) {
        return jdbcClient.sql("""
                SELECT operation_row.merchant_id, operation_row.operation, operation_row.key_hash,
                       operation_row.input_hash, operation_row.result_ref, operation_row.created_at,
                       (authorization_row.id IS NOT NULL AND owner_row.id IS NOT NULL
                           AND (operation_row.operation <> 'VOID' OR void_row.authorization_id IS NOT NULL)
                           AND (operation_row.operation <> 'CAPTURE' OR capture_row.id IS NOT NULL)) AS valid_result
                FROM mock_psp.psp_operations AS operation_row
                LEFT JOIN mock_psp.captures AS capture_row
                    ON operation_row.operation = 'CAPTURE' AND operation_row.result_ref = CAST(capture_row.id AS TEXT)
                LEFT JOIN mock_psp.authorizations AS authorization_row
                    ON authorization_row.merchant_id = operation_row.merchant_id
                    AND ((operation_row.operation IN ('AUTHORIZE', 'VOID')
                          AND operation_row.result_ref = CAST(authorization_row.id AS TEXT))
                        OR (operation_row.operation = 'CAPTURE' AND authorization_row.id = capture_row.authorization_id))
                LEFT JOIN mock_psp.authorization_voids AS void_row ON void_row.authorization_id = authorization_row.id
                LEFT JOIN mock_psp.payment_methods AS payment_method_row ON payment_method_row.id = authorization_row.method_id
                LEFT JOIN mock_psp.payment_customers AS owner_row
                    ON owner_row.id = payment_method_row.customer_id AND owner_row.merchant_id = operation_row.merchant_id
                WHERE operation_row.merchant_id = :merchantId AND operation_row.operation = :operation
                    AND operation_row.key_hash = :keyHash
                """).params(Map.of("merchantId", merchantId, "operation", operation.name(), "keyHash", keyHash.value())).query(JdbcPspOperationRepository::mapOperation).list().stream().findFirst();
    }

    private static PspOperation mapOperation(ResultSet resultSet, int rowNumber) throws SQLException {
        try {
            if (!resultSet.getBoolean("valid_result")) {
                throw new IllegalStateException("Stored PSP operation has no authorized result");
            }
            OffsetDateTime createdAt = resultSet.getObject("created_at", OffsetDateTime.class);
            if (createdAt == null) {
                throw new IllegalArgumentException("Stored PSP operation lacks acceptance time");
            }
            return new PspOperation(resultSet.getString("merchant_id"),
                    PspStoredValues.enumValue(PspOperationType.class, resultSet.getString("operation")),
                    new OperationDigest(resultSet.getString("key_hash")),
                    new OperationDigest(resultSet.getString("input_hash")),
                    PspStoredValues.uuid(resultSet.getString("result_ref")),
                    createdAt.toInstant());
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Stored PSP operation is invalid", exception);
        }
    }
    @Override
    public PspOperation save(PspOperation operation) {
        PspJdbcTransaction.require(dataSource, jdbcClient);
        int inserted = jdbcClient.sql("""
                INSERT INTO mock_psp.psp_operations (merchant_id, operation, key_hash, input_hash, result_ref, created_at)
                SELECT authorization_row.merchant_id, :operation, :keyHash, :inputHash, :resultReference, :createdAt
                FROM mock_psp.authorizations AS authorization_row
                INNER JOIN mock_psp.payment_methods AS payment_method_row ON payment_method_row.id = authorization_row.method_id
                INNER JOIN mock_psp.payment_customers AS owner_row
                    ON owner_row.id = payment_method_row.customer_id AND owner_row.merchant_id = authorization_row.merchant_id
                LEFT JOIN mock_psp.authorization_voids AS void_row ON void_row.authorization_id = authorization_row.id
                LEFT JOIN mock_psp.captures AS capture_row ON capture_row.authorization_id = authorization_row.id
                WHERE authorization_row.merchant_id = :merchantId
                    AND ((:operation = 'AUTHORIZE' AND CAST(authorization_row.id AS TEXT) = :resultReference)
                        OR (:operation = 'VOID' AND CAST(void_row.authorization_id AS TEXT) = :resultReference)
                        OR (:operation = 'CAPTURE' AND CAST(capture_row.id AS TEXT) = :resultReference))
                """).params(Map.of("merchantId", operation.merchantId(), "operation", operation.operation().name(),
                "keyHash", operation.keyHash().value(), "inputHash", operation.inputHash().value(),
                "resultReference", operation.resultId().toString(), "createdAt", timestamp(operation.createdAt()))).update();
        if (inserted != 1) {
            throw new IllegalStateException("PSP write state conflict");
        }
        return operation;
    }

    private static OffsetDateTime timestamp(Instant instant) {
        if (instant == null) {
            return null;
        }
        if (instant.getNano() % 1000 != 0) {
            throw new IllegalArgumentException("PSP timestamp is not representable in PostgreSQL");
        }
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

}
