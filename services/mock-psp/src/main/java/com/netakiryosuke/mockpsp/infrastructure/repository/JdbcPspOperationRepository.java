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
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPspOperationRepository implements PspOperationRepository {
    private final NamedParameterJdbcTemplate jdbcTemplate;

    public JdbcPspOperationRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<PspOperation> findByMerchantIdAndOperationAndKeyHash(String merchantId, PspOperationType operation, OperationDigest keyHash) {
        return jdbcTemplate.query("""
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
                """, Map.of("merchantId", merchantId, "operation", operation.name(), "keyHash", keyHash.value()),
                JdbcPspOperationRepository::mapOperation).stream().findFirst();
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
}
