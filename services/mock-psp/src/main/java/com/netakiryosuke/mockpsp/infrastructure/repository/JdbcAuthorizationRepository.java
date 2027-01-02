package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.entity.AuthorizationVoid;
import com.netakiryosuke.mockpsp.domain.entity.Capture;
import com.netakiryosuke.mockpsp.domain.repository.AuthorizationRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationState;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationState;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcAuthorizationRepository implements AuthorizationRepository {
    private final JdbcClient jdbcClient;

    public JdbcAuthorizationRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public Optional<Authorization> findByMerchantIdAndId(String merchantId, AuthorizationId authorizationId) {
        return findByMerchantIdAndIdOrCaptureId(merchantId, authorizationId.value(), null);
    }

    @Override
    public Optional<Authorization> findByMerchantIdAndCaptureId(String merchantId, CaptureId captureId) {
        return findByMerchantIdAndIdOrCaptureId(merchantId, null, captureId.value());
    }

    private Optional<Authorization> findByMerchantIdAndIdOrCaptureId(String merchantId, UUID authorizationId, UUID captureId) {
        return jdbcClient.sql("""
                SELECT
                    authorization_row.id,
                    authorization_row.method_id,
                    authorization_row.merchant_id,
                    authorization_row.merchant_attempt_id,
                    authorization_row.amount,
                    authorization_row.currency,
                    authorization_row.state,
                    authorization_row.final_outcome,
                    authorization_row.effective_at,
                    authorization_row.planned_expires_at,
                    authorization_row.expires_at,
                    authorization_row.failure_code,
                    authorization_row.version,
                    acceptance.created_at AS accepted_at,
                    void_row.authorization_id AS void_id,
                    void_row.state AS void_state,
                    void_row.final_outcome AS void_outcome,
                    void_row.effective_at AS void_effective_at,
                    void_row.failure_code AS void_failure_code,
                    void_operation.created_at AS void_accepted_at,
                    capture_row.id AS capture_id,
                    capture_row.amount AS capture_amount,
                    capture_row.currency AS capture_currency,
                    capture_row.state AS capture_state,
                    capture_row.final_outcome AS capture_outcome,
                    capture_row.effective_at AS capture_effective_at,
                    capture_row.failure_code AS capture_failure_code,
                    capture_operation.created_at AS capture_accepted_at
                FROM mock_psp.authorizations AS authorization_row
                INNER JOIN mock_psp.payment_methods AS payment_method_row
                    ON payment_method_row.id = authorization_row.method_id
                INNER JOIN mock_psp.payment_customers AS payment_customer_row
                    ON payment_customer_row.id = payment_method_row.customer_id
                    AND payment_customer_row.merchant_id = authorization_row.merchant_id
                LEFT JOIN mock_psp.psp_operations AS acceptance
                    ON acceptance.merchant_id = authorization_row.merchant_id
                    AND acceptance.operation = 'AUTHORIZE'
                    AND acceptance.result_ref = CAST(authorization_row.id AS TEXT)
                LEFT JOIN mock_psp.authorization_voids AS void_row
                    ON void_row.authorization_id = authorization_row.id
                LEFT JOIN mock_psp.psp_operations AS void_operation
                    ON void_operation.merchant_id = authorization_row.merchant_id
                    AND void_operation.operation = 'VOID'
                    AND void_operation.result_ref = CAST(authorization_row.id AS TEXT)
                LEFT JOIN mock_psp.captures AS capture_row
                    ON capture_row.authorization_id = authorization_row.id
                LEFT JOIN mock_psp.psp_operations AS capture_operation
                    ON capture_operation.merchant_id = authorization_row.merchant_id
                    AND capture_operation.operation = 'CAPTURE'
                    AND capture_operation.result_ref = CAST(capture_row.id AS TEXT)
                WHERE authorization_row.merchant_id = :merchantId
                    AND (authorization_row.id = CAST(:authorizationId AS UUID)
                        OR capture_row.id = CAST(:captureId AS UUID))
                """)
                .param("merchantId", merchantId)
                .param("authorizationId", authorizationId)
                .param("captureId", captureId)
                .query(JdbcAuthorizationRepository::mapAuthorization)
                .optional();
    }

    @Override
    public Optional<Authorization> findByMerchantIdAndMerchantAttemptId(String merchantId, MerchantAttemptId merchantAttemptId) {
        return jdbcClient.sql("""
                SELECT
                    id
                FROM mock_psp.authorizations
                WHERE merchant_id = :merchantId
                    AND merchant_attempt_id = :merchantAttemptId
                """)
                .param("merchantId", merchantId)
                .param("merchantAttemptId", merchantAttemptId.value())
                .query(UUID.class)
                .optional()
                .flatMap(id -> findByMerchantIdAndId(merchantId, new AuthorizationId(id)));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Authorization> findForUpdateByMerchantIdAndId(String merchantId, AuthorizationId authorizationId) {
        return loadForUpdate(merchantId, authorizationId);
    }

    private Optional<Authorization> loadForUpdate(String merchantId, AuthorizationId authorizationId) {
        List<UUID> locked = jdbcClient.sql("""
                SELECT
                    id
                FROM mock_psp.authorizations
                WHERE merchant_id = :merchantId
                    AND id = :authorizationId
                FOR UPDATE
                """)
                .param("merchantId", merchantId)
                .param("authorizationId", authorizationId.value())
                .query(UUID.class)
                .list();
        return locked.isEmpty() ? Optional.empty() : findByMerchantIdAndId(merchantId, authorizationId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Authorization save(Authorization authorization) {
        if (authorization.version() == 0) {
            insert(authorization);
        } else {
            Authorization current = loadForUpdate(authorization.merchantId(), authorization.id())
                    .orElseThrow(() -> new IllegalStateException("Authorization not found"));
            requirePersistableUpdate(current, authorization);
            update(current, authorization, current.version());
        }
        return authorization;
    }

    private static void requirePersistableUpdate(Authorization current, Authorization replacement) {
        long versionAdvance = replacement.version() - current.version();
        boolean newCapture = current.capture() == null && replacement.capture() != null;
        boolean newVoid = current.authorizationVoid() == null && replacement.authorizationVoid() != null;
        if ((newCapture && newVoid) || (versionAdvance != 1 && (versionAdvance != 2 || newCapture == newVoid))) {
            throw new IllegalStateException("Authorization version conflict");
        }
        if (!current.id().equals(replacement.id())
                || !Objects.equals(current.merchantId(), replacement.merchantId())
                || !current.paymentMethodId().equals(replacement.paymentMethodId())
                || !current.merchantAttemptId().equals(replacement.merchantAttemptId())
                || !current.amount().equals(replacement.amount())
                || !current.decision().equals(replacement.decision())
                || (current.expiresAt() != null && !current.expiresAt().equals(replacement.expiresAt()))) {
            throw new IllegalStateException("Authorization immutable evidence conflict");
        }
        Capture currentCapture = current.capture();
        Capture replacementCapture = replacement.capture();
        if (currentCapture != null && (replacementCapture == null
                || !currentCapture.id().equals(replacementCapture.id())
                || !currentCapture.authorizationId().equals(replacementCapture.authorizationId())
                || !currentCapture.amount().equals(replacementCapture.amount())
                || !currentCapture.acceptedAt().equals(replacementCapture.acceptedAt())
                || !currentCapture.decision().equals(replacementCapture.decision()))) {
            throw new IllegalStateException("Capture immutable evidence conflict");
        }
        AuthorizationVoid currentVoid = current.authorizationVoid();
        AuthorizationVoid replacementVoid = replacement.authorizationVoid();
        if (currentVoid != null && (replacementVoid == null
                || !currentVoid.authorizationId().equals(replacementVoid.authorizationId())
                || !currentVoid.decision().equals(replacementVoid.decision()))) {
            throw new IllegalStateException("Void immutable evidence conflict");
        }
    }

    private void insert(Authorization authorization) {
        MapSqlParameterSource parameters = authorizationParameters(authorization);
        int inserted = jdbcClient.sql("""
                INSERT INTO mock_psp.authorizations
                    (id, method_id, merchant_id, merchant_attempt_id, amount, currency, state, final_outcome,
                     effective_at, planned_expires_at, expires_at, failure_code, version)
                SELECT
                    :authorizationId,
                    payment_method_row.id,
                    payment_customer_row.merchant_id,
                    :merchantAttemptId,
                    :amount,
                    :currency,
                    :state,
                    :finalOutcome,
                    :effectiveAt,
                    :plannedExpiresAt,
                    :expiresAt,
                    :failureCode,
                    :version
                FROM mock_psp.payment_methods AS payment_method_row
                INNER JOIN mock_psp.payment_customers AS payment_customer_row
                    ON payment_customer_row.id = payment_method_row.customer_id
                WHERE payment_method_row.id = :paymentMethodId
                    AND payment_customer_row.merchant_id = :merchantId
                ON CONFLICT DO NOTHING
                """)
                .paramSource(parameters)
                .update();
        if (inserted != 1) {
            throw new IllegalStateException("PSP write state conflict");
        }
    }

    private void update(Authorization current, Authorization authorization, long expectedVersion) {
        MapSqlParameterSource parameters = authorizationParameters(authorization)
                .addValue("expectedVersion", expectedVersion);
        if (authorization.capture() != null) {
            timestamp(authorization.capture().acceptedAt());
            timestamp(authorization.capture().decision().effectiveAt());
        }
        if (authorization.authorizationVoid() != null) {
            timestamp(authorization.authorizationVoid().decision().effectiveAt());
        }
        saveCapture(current.capture(), authorization.capture());
        saveVoid(current.authorizationVoid(), authorization.authorizationVoid());
        int updated = jdbcClient.sql("""
                UPDATE mock_psp.authorizations
                SET state = :state,
                    expires_at = :expiresAt,
                    version = :version
                WHERE id = :authorizationId
                    AND merchant_id = :merchantId
                    AND version = :expectedVersion
                """)
                .paramSource(parameters)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("Authorization version conflict");
        }
    }

    private void saveCapture(Capture current, Capture replacement) {
        if (replacement == null) {
            return;
        }
        if (current == null) {
            int inserted = jdbcClient.sql("""
                    INSERT INTO mock_psp.captures
                        (id, authorization_id, amount, currency, state, final_outcome, effective_at, failure_code)
                    VALUES (:captureId, :authorizationId, :amount, :currency, :state, :finalOutcome,
                            :effectiveAt, :failureCode)
                    """)
                    .paramSource(operationParameters(replacement.state(), replacement.decision())
                            .addValue("captureId", replacement.id().value())
                            .addValue("authorizationId", replacement.authorizationId().value())
                            .addValue("amount", replacement.amount().amount())
                            .addValue("currency", replacement.amount().currency().name()))
                    .update();
            if (inserted != 1) {
                throw new IllegalStateException("PSP write state conflict");
            }
        } else if (current.state() != replacement.state()) {
            int updated = jdbcClient.sql("""
                    UPDATE mock_psp.captures
                    SET state = :state
                    WHERE id = :captureId
                        AND state = 'PENDING'
                    """)
                    .param("state", replacement.state().name())
                    .param("captureId", replacement.id().value())
                    .update();
            if (updated != 1) {
                throw new IllegalStateException("Capture state conflict");
            }
        }
    }

    private void saveVoid(AuthorizationVoid current, AuthorizationVoid replacement) {
        if (replacement == null) {
            return;
        }
        if (current == null) {
            int inserted = jdbcClient.sql("""
                    INSERT INTO mock_psp.authorization_voids
                        (authorization_id, state, final_outcome, effective_at, failure_code)
                    VALUES (:authorizationId, :state, :finalOutcome, :effectiveAt, :failureCode)
                    """)
                    .paramSource(operationParameters(replacement.state(), replacement.decision())
                            .addValue("authorizationId", replacement.authorizationId().value()))
                    .update();
            if (inserted != 1) {
                throw new IllegalStateException("PSP write state conflict");
            }
        } else if (current.state() != replacement.state()) {
            int updated = jdbcClient.sql("""
                    UPDATE mock_psp.authorization_voids
                    SET state = :state
                    WHERE authorization_id = :authorizationId
                        AND state = 'PENDING'
                    """)
                    .param("state", replacement.state().name())
                    .param("authorizationId", replacement.authorizationId().value())
                    .update();
            if (updated != 1) {
                throw new IllegalStateException("Void state conflict");
            }
        }
    }

    private static MapSqlParameterSource authorizationParameters(Authorization authorization) {
        return new MapSqlParameterSource()
                .addValue("authorizationId", authorization.id().value())
                .addValue("paymentMethodId", authorization.paymentMethodId().value())
                .addValue("merchantId", authorization.merchantId())
                .addValue("merchantAttemptId", authorization.merchantAttemptId().value())
                .addValue("amount", authorization.amount().amount())
                .addValue("currency", authorization.amount().currency().name())
                .addValue("state", authorization.state().name())
                .addValue("finalOutcome", authorization.decision().outcome().name())
                .addValue("effectiveAt", timestamp(authorization.decision().effectiveAt()))
                .addValue("plannedExpiresAt", timestamp(authorization.decision().plannedExpiresAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("expiresAt", timestamp(authorization.expiresAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("failureCode", failureCode(authorization.decision().failureCode()), Types.VARCHAR)
                .addValue("version", authorization.version());
    }

    private static MapSqlParameterSource operationParameters(OperationState state, OperationDecision decision) {
        return new MapSqlParameterSource()
                .addValue("state", state.name())
                .addValue("finalOutcome", decision.outcome().name())
                .addValue("effectiveAt", timestamp(decision.effectiveAt()))
                .addValue("failureCode", failureCode(decision.failureCode()), Types.VARCHAR);
    }

    private static Authorization mapAuthorization(ResultSet resultSet, int rowNumber) throws SQLException {
        try {
            AuthorizationId authorizationId = new AuthorizationId(resultSet.getObject("id", UUID.class));
            Instant effectiveAt = instant(resultSet, "effective_at");
            Instant acceptedAt = instant(resultSet, "accepted_at");
            if (acceptedAt == null || effectiveAt == null || acceptedAt.isAfter(effectiveAt)) {
                throw new IllegalArgumentException("Authorization lacks acceptance evidence");
            }
            AuthorizationDecision decision = new AuthorizationDecision(
                    PspStoredValues.enumValue(AuthorizationOutcome.class, resultSet.getString("final_outcome")), effectiveAt,
                    instant(resultSet, "planned_expires_at"), failureCode(resultSet.getString("failure_code")));
            AuthorizationState authorizationState = PspStoredValues.enumValue(AuthorizationState.class, resultSet.getString("state"));
            Instant expiresAt = instant(resultSet, "expires_at");
            return new Authorization(authorizationId,
                    new PaymentMethodId(resultSet.getObject("method_id", UUID.class)), resultSet.getString("merchant_id"),
                    new MerchantAttemptId(resultSet.getObject("merchant_attempt_id", UUID.class)),
                    new Money(resultSet.getLong("amount"), PspStoredValues.enumValue(Money.Currency.class, resultSet.getString("currency"))),
                    authorizationState, decision, expiresAt, resultSet.getLong("version"),
                    mapVoid(resultSet, authorizationId, authorizationState, effectiveAt, expiresAt),
                    mapCapture(resultSet, authorizationId));
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Stored authorization is invalid", exception);
        }
    }

    private static Capture mapCapture(ResultSet resultSet, AuthorizationId authorizationId) throws SQLException {
        UUID captureId = resultSet.getObject("capture_id", UUID.class);
        if (captureId == null) {
            return null;
        }
        return new Capture(new CaptureId(captureId), authorizationId,
                new Money(resultSet.getLong("capture_amount"),
                        PspStoredValues.enumValue(Money.Currency.class, resultSet.getString("capture_currency"))),
                PspStoredValues.enumValue(OperationState.class, resultSet.getString("capture_state")), instant(resultSet, "capture_accepted_at"),
                new OperationDecision(PspStoredValues.enumValue(OperationOutcome.class, resultSet.getString("capture_outcome")),
                        instant(resultSet, "capture_effective_at"), failureCode(resultSet.getString("capture_failure_code"))));
    }

    private static AuthorizationVoid mapVoid(ResultSet resultSet, AuthorizationId authorizationId,
            AuthorizationState authorizationState, Instant authorizedAt, Instant expiresAt) throws SQLException {
        Instant acceptedAt = instant(resultSet, "void_accepted_at");
        if (resultSet.getObject("void_id", UUID.class) == null) {
            if (acceptedAt != null) {
                throw new IllegalArgumentException("Void operation has no corresponding history");
            }
            return null;
        }
        OperationState voidState = PspStoredValues.enumValue(OperationState.class, resultSet.getString("void_state"));
        Instant effectiveAt = instant(resultSet, "void_effective_at");
        boolean noActionExpired = authorizationState == AuthorizationState.EXPIRED && voidState == OperationState.SUCCEEDED;
        if (acceptedAt == null || expiresAt == null || effectiveAt == null || acceptedAt.isBefore(authorizedAt)
                || acceptedAt.isAfter(effectiveAt)
                || (noActionExpired ? acceptedAt.isBefore(expiresAt) || !Objects.equals(acceptedAt, effectiveAt)
                        : !acceptedAt.isBefore(expiresAt))) {
            throw new IllegalArgumentException("Void lacks valid acceptance evidence");
        }
        return new AuthorizationVoid(authorizationId, voidState,
                new OperationDecision(PspStoredValues.enumValue(OperationOutcome.class, resultSet.getString("void_outcome")),
                        effectiveAt, failureCode(resultSet.getString("void_failure_code"))));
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

    private static String failureCode(FailureCode code) {
        return code == null ? null : code.name();
    }

    private static FailureCode failureCode(String value) {
        return value == null ? null : PspStoredValues.enumValue(FailureCode.class, value);
    }
}
