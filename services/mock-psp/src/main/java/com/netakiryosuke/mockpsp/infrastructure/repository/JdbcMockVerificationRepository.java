package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.domain.entity.MockVerification;
import com.netakiryosuke.mockpsp.domain.repository.MockVerificationRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.VerificationId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcMockVerificationRepository implements MockVerificationRepository {
    private final JdbcClient jdbcClient;

    public JdbcMockVerificationRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public Optional<MockVerification> findByMerchantIdAndId(String merchantId, VerificationId verificationId) {
        return jdbcClient.sql("""
                SELECT
                    verification_row.id,
                    verification_row.token_digest,
                    verification_row.key_version,
                    verification_row.method_id,
                    verification_row.expires_at,
                    verification_row.used_at
                FROM mock_psp.mock_verifications AS verification_row
                INNER JOIN mock_psp.payment_methods AS method_row
                    ON method_row.id = verification_row.method_id
                INNER JOIN mock_psp.payment_customers AS customer_row
                    ON customer_row.id = method_row.customer_id
                WHERE customer_row.merchant_id = :merchantId
                    AND verification_row.id = :verificationId
                """)
                .param("merchantId", merchantId)
                .param("verificationId", verificationId.value())
                .query(JdbcMockVerificationRepository::mapVerification)
                .optional();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<MockVerification> findForUpdateByIdAndPaymentMethodId(VerificationId verificationId, PaymentMethodId paymentMethodId) {
        return jdbcClient.sql("""
                SELECT
                    id,
                    token_digest,
                    key_version,
                    method_id,
                    expires_at,
                    used_at
                FROM mock_psp.mock_verifications
                WHERE id = :verificationId
                    AND method_id = :paymentMethodId
                FOR UPDATE
                """)
                .param("verificationId", verificationId.value())
                .param("paymentMethodId", paymentMethodId.value())
                .query(JdbcMockVerificationRepository::mapVerification)
                .optional();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public MockVerification save(MockVerification verification) {
        Instant acceptedAt = verification.usedAt();
        if (acceptedAt == null) {
            throw new IllegalArgumentException("Verification is not consumed");
        }
        int updated = jdbcClient.sql("""
                UPDATE mock_psp.mock_verifications
                SET used_at = :acceptedAt
                WHERE id = :verificationId
                    AND method_id = :paymentMethodId
                    AND token_digest = :tokenDigest
                    AND key_version = :keyVersion
                    AND expires_at = :expiresAt
                    AND used_at IS NULL
                    AND :acceptedAt < expires_at
                """)
                .paramSource(new MapSqlParameterSource()
                        .addValue("acceptedAt", timestamp(acceptedAt))
                        .addValue("verificationId", verification.id().value())
                        .addValue("paymentMethodId", verification.paymentMethodId().value())
                        .addValue("tokenDigest", verification.tokenDigest().value())
                        .addValue("keyVersion", verification.keyVersion())
                        .addValue("expiresAt", timestamp(verification.expiresAt())))
                .update();
        if (updated != 1) {
            throw new IllegalStateException("Verification is unavailable");
        }
        return verification;
    }

    private static MockVerification mapVerification(ResultSet resultSet, int rowNumber) throws SQLException {
        try {
            return new MockVerification(new VerificationId(resultSet.getObject("id", UUID.class)),
                    new OperationDigest(resultSet.getString("token_digest")), resultSet.getString("key_version"),
                    new PaymentMethodId(resultSet.getObject("method_id", UUID.class)),
                    instant(resultSet, "expires_at"), instant(resultSet, "used_at"));
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Stored verification is invalid", exception);
        }
    }

    private static Instant instant(ResultSet resultSet, String column) throws SQLException {
        OffsetDateTime value = resultSet.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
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
