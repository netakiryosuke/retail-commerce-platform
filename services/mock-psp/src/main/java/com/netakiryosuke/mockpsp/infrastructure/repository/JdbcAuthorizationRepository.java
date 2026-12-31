package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.entity.AuthorizationAcceptance;
import com.netakiryosuke.mockpsp.domain.entity.AuthorizationVoid;
import com.netakiryosuke.mockpsp.domain.entity.Capture;
import com.netakiryosuke.mockpsp.domain.entity.MockVerification;
import com.netakiryosuke.mockpsp.domain.entity.PspOperation;
import com.netakiryosuke.mockpsp.domain.repository.AuthorizationRepository;
import com.netakiryosuke.mockpsp.domain.repository.PspOperationRepository;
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
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class JdbcAuthorizationRepository implements AuthorizationRepository {
    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final PspOperationRepository operationRepository;

    public JdbcAuthorizationRepository(NamedParameterJdbcTemplate jdbcTemplate, PspOperationRepository operationRepository) {
        this.jdbcTemplate = jdbcTemplate;
        this.operationRepository = operationRepository;
    }

    @Override
    public Optional<Authorization> findById(String merchantId, AuthorizationId authorizationId) {
        return find(merchantId, authorizationId.value(), null);
    }

    @Override
    public Optional<Authorization> findByMerchantAttemptId(String merchantId, MerchantAttemptId merchantAttemptId) {
        return find(merchantId, null, merchantAttemptId.value());
    }

    private Optional<Authorization> find(String merchantId, UUID authorizationId, UUID merchantAttemptId) {
        return jdbcTemplate.query("""
                SELECT a.id, a.method_id, a.merchant_id, a.merchant_attempt_id, a.amount, a.currency,
                       a.state, a.final_outcome, a.effective_at, a.planned_expires_at, a.expires_at,
                       a.failure_code, a.version, acceptance.created_at AS accepted_at,
                       v.authorization_id AS void_id, v.state AS void_state,
                       v.final_outcome AS void_outcome, v.effective_at AS void_effective_at,
                       v.failure_code AS void_failure_code,
                       c.id AS capture_id, c.amount AS capture_amount, c.currency AS capture_currency,
                       c.state AS capture_state, c.final_outcome AS capture_outcome,
                       c.effective_at AS capture_effective_at, c.failure_code AS capture_failure_code,
                       capture_operation.created_at AS capture_accepted_at
                FROM mock_psp.authorizations AS a
                JOIN mock_psp.payment_methods AS m ON m.id = a.method_id
                JOIN mock_psp.payment_customers AS customer
                    ON customer.id = m.customer_id AND customer.merchant_id = a.merchant_id
                LEFT JOIN mock_psp.psp_operations AS acceptance
                    ON acceptance.merchant_id = a.merchant_id AND acceptance.operation = 'AUTHORIZE'
                    AND acceptance.result_ref = CAST(a.id AS TEXT)
                LEFT JOIN mock_psp.authorization_voids AS v ON v.authorization_id = a.id
                LEFT JOIN mock_psp.captures AS c ON c.authorization_id = a.id
                LEFT JOIN mock_psp.psp_operations AS capture_operation
                    ON capture_operation.merchant_id = a.merchant_id AND capture_operation.operation = 'CAPTURE'
                    AND capture_operation.result_ref = CAST(c.id AS TEXT)
                WHERE a.merchant_id = :merchantId
                    AND (a.id = CAST(:authorizationId AS UUID) OR a.merchant_attempt_id = CAST(:merchantAttemptId AS UUID))
                """, new MapSqlParameterSource().addValue("merchantId", merchantId)
                        .addValue("authorizationId", authorizationId).addValue("merchantAttemptId", merchantAttemptId),
                JdbcAuthorizationRepository::mapAuthorization).stream().findFirst();
    }

    @Override
    public Optional<Authorization> findByIdForUpdate(String merchantId, AuthorizationId authorizationId) {
        requireTransaction();
        List<UUID> locked = jdbcTemplate.queryForList("""
                SELECT id FROM mock_psp.authorizations
                WHERE merchant_id = :merchantId AND id = :authorizationId FOR UPDATE
                """, Map.of("merchantId", merchantId, "authorizationId", authorizationId.value()), UUID.class);
        return locked.isEmpty() ? Optional.empty() : findById(merchantId, authorizationId);
    }

    @Override
    public void insert(AuthorizationAcceptance acceptance, PspOperation authorizationOperation) {
        requireTransaction();
        Authorization authorization = acceptance.authorization();
        requireOperation(authorizationOperation, authorization.merchantId(), PspOperationType.AUTHORIZE,
                authorization.id().value(), acceptance.acceptedAt());
        MapSqlParameterSource parameters = authorizationParameters(authorization);
        timestamp(authorizationOperation.createdAt());
        lockActivePaymentMethod(authorization);
        consumeVerification(acceptance.consumedVerification(), acceptance.acceptedAt());
        jdbcTemplate.update("""
                INSERT INTO mock_psp.authorizations
                    (id, method_id, merchant_id, merchant_attempt_id, amount, currency, state, final_outcome,
                     effective_at, planned_expires_at, expires_at, failure_code, version)
                VALUES (:authorizationId, :paymentMethodId, :merchantId, :merchantAttemptId, :amount, :currency,
                        :state, :finalOutcome, :effectiveAt, :plannedExpiresAt, :expiresAt, :failureCode, :version)
                """, parameters);
        operationRepository.insert(authorizationOperation);
    }

    private void lockActivePaymentMethod(Authorization authorization) {
        List<UUID> locked = jdbcTemplate.queryForList("""
                SELECT m.id FROM mock_psp.payment_methods AS m
                JOIN mock_psp.payment_customers AS customer ON customer.id = m.customer_id
                WHERE m.id = :paymentMethodId AND customer.merchant_id = :merchantId AND m.state = 'ACTIVE'
                FOR UPDATE OF m
                """, Map.of("paymentMethodId", authorization.paymentMethodId().value(),
                        "merchantId", authorization.merchantId()), UUID.class);
        if (locked.isEmpty()) {
            throw new IllegalStateException("Payment method not active or not owned by merchant");
        }
    }

    private void consumeVerification(MockVerification verification, Instant acceptedAt) {
        int updated = jdbcTemplate.update("""
                UPDATE mock_psp.mock_verifications
                SET used_at = :acceptedAt
                WHERE id = :verificationId AND method_id = :paymentMethodId AND token_digest = :tokenDigest
                    AND key_version = :keyVersion AND expires_at = :expiresAt AND used_at IS NULL
                    AND :acceptedAt < expires_at
                """, new MapSqlParameterSource().addValue("acceptedAt", timestamp(acceptedAt))
                        .addValue("verificationId", verification.id().value())
                        .addValue("paymentMethodId", verification.paymentMethodId().value())
                        .addValue("tokenDigest", verification.tokenDigest().value())
                        .addValue("keyVersion", verification.keyVersion())
                        .addValue("expiresAt", timestamp(verification.expiresAt())));
        if (updated != 1) {
            throw new IllegalStateException("Verification is unavailable");
        }
    }

    @Override
    public void update(Authorization authorization, long expectedVersion, Optional<PspOperation> newOperation) {
        requireTransaction();
        Authorization current = findByIdForUpdate(authorization.merchantId(), authorization.id())
                .orElseThrow(() -> new IllegalStateException("Authorization not found"));
        validateUpdate(current, authorization, expectedVersion, newOperation);
        MapSqlParameterSource parameters = authorizationParameters(authorization).addValue("expectedVersion", expectedVersion);
        newOperation.ifPresent(operation -> timestamp(operation.createdAt()));
        if (authorization.capture() != null) {
            timestamp(authorization.capture().acceptedAt());
            timestamp(authorization.capture().decision().effectiveAt());
        }
        if (authorization.authorizationVoid() != null) {
            timestamp(authorization.authorizationVoid().decision().effectiveAt());
        }
        saveCapture(current.capture(), authorization.capture());
        saveVoid(current.authorizationVoid(), authorization.authorizationVoid());
        int updated = jdbcTemplate.update("""
                UPDATE mock_psp.authorizations SET state = :state, expires_at = :expiresAt, version = :version
                WHERE id = :authorizationId AND merchant_id = :merchantId AND version = :expectedVersion
                """, parameters);
        if (updated != 1) {
            throw new IllegalStateException("Authorization version conflict");
        }
        newOperation.ifPresent(operationRepository::insert);
    }

    private static void validateUpdate(Authorization current, Authorization replacement, long expectedVersion,
            Optional<PspOperation> newOperation) {
        if (current.version() != expectedVersion || replacement.version() <= expectedVersion
                || !current.paymentMethodId().equals(replacement.paymentMethodId())
                || !current.merchantAttemptId().equals(replacement.merchantAttemptId())
                || !current.amount().equals(replacement.amount()) || !current.decision().equals(replacement.decision())
                || (current.expiresAt() != null && !Objects.equals(current.expiresAt(), replacement.expiresAt()))) {
            throw new IllegalStateException("Authorization identity or version conflict");
        }
        if (current.state() == AuthorizationState.DECLINED || current.state() == AuthorizationState.CAPTURED
                || current.state() == AuthorizationState.VOIDED
                || (current.state() == AuthorizationState.EXPIRED && replacement.state() != AuthorizationState.EXPIRED)
                || (current.state() != AuthorizationState.PENDING && replacement.state() == AuthorizationState.PENDING)) {
            throw new IllegalStateException("Authorization state cannot regress");
        }
        validateCaptureUpdate(current.capture(), replacement.capture());
        validateVoidUpdate(current.authorizationVoid(), replacement.authorizationVoid());
        boolean newCapture = current.capture() == null && replacement.capture() != null;
        boolean newVoid = current.authorizationVoid() == null && replacement.authorizationVoid() != null;
        if (newCapture && newVoid || newOperation.isPresent() != (newCapture || newVoid)) {
            throw new IllegalStateException("Operation history and authorization change conflict");
        }
        if (newCapture) {
            Capture capture = replacement.capture();
            requireOperation(newOperation.orElseThrow(), replacement.merchantId(), PspOperationType.CAPTURE,
                    capture.id().value(), capture.acceptedAt());
        }
        if (newVoid) {
            PspOperation operation = newOperation.orElseThrow();
            AuthorizationVoid authorizationVoid = replacement.authorizationVoid();
            requireOperation(operation, replacement.merchantId(), PspOperationType.VOID,
                    replacement.id().value(), operation.createdAt());
            if (operation.createdAt().isBefore(replacement.decision().effectiveAt())
                    || operation.createdAt().isAfter(authorizationVoid.decision().effectiveAt())
                    || (replacement.state() == AuthorizationState.EXPIRED
                            ? operation.createdAt().isBefore(replacement.expiresAt())
                            : !operation.createdAt().isBefore(replacement.expiresAt()))) {
                throw new IllegalStateException("Void acceptance time conflict");
            }
        }
    }

    private static void validateCaptureUpdate(Capture current, Capture replacement) {
        if (current != null && (replacement == null || !current.id().equals(replacement.id())
                || !current.amount().equals(replacement.amount()) || !current.decision().equals(replacement.decision())
                || !Objects.equals(current.acceptedAt(), replacement.acceptedAt())
                || (current.state() != OperationState.PENDING && current.state() != replacement.state()))) {
            throw new IllegalStateException("Capture history is immutable");
        }
    }

    private static void validateVoidUpdate(AuthorizationVoid current, AuthorizationVoid replacement) {
        if (current != null && (replacement == null || !current.decision().equals(replacement.decision())
                || (current.state() != OperationState.PENDING && current.state() != replacement.state()))) {
            throw new IllegalStateException("Void history is immutable");
        }
    }

    private static void requireOperation(PspOperation operation, String merchantId,
            PspOperationType operationType, UUID resultId, Instant acceptedAt) {
        if (!Objects.equals(operation.merchantId(), merchantId) || operation.operation() != operationType
                || !operation.resultId().equals(resultId) || !Objects.equals(operation.createdAt(), acceptedAt)) {
            throw new IllegalArgumentException("PSP operation does not match its authorization");
        }
    }

    private void saveCapture(Capture current, Capture replacement) {
        if (replacement == null) {
            return;
        }
        if (current == null) {
            jdbcTemplate.update("""
                    INSERT INTO mock_psp.captures
                        (id, authorization_id, amount, currency, state, final_outcome, effective_at, failure_code)
                    VALUES (:captureId, :authorizationId, :amount, :currency, :state, :finalOutcome,
                            :effectiveAt, :failureCode)
                    """, operationParameters(replacement.state(), replacement.decision())
                            .addValue("captureId", replacement.id().value())
                            .addValue("authorizationId", replacement.authorizationId().value())
                            .addValue("amount", replacement.amount().amount())
                            .addValue("currency", replacement.amount().currency().name()));
        } else if (current.state() != replacement.state()) {
            int updated = jdbcTemplate.update("""
                    UPDATE mock_psp.captures SET state = :state WHERE id = :captureId AND state = 'PENDING'
                    """, Map.of("state", replacement.state().name(), "captureId", replacement.id().value()));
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
            jdbcTemplate.update("""
                    INSERT INTO mock_psp.authorization_voids
                        (authorization_id, state, final_outcome, effective_at, failure_code)
                    VALUES (:authorizationId, :state, :finalOutcome, :effectiveAt, :failureCode)
                    """, operationParameters(replacement.state(), replacement.decision())
                            .addValue("authorizationId", replacement.authorizationId().value()));
        } else if (current.state() != replacement.state()) {
            int updated = jdbcTemplate.update("""
                    UPDATE mock_psp.authorization_voids SET state = :state
                    WHERE authorization_id = :authorizationId AND state = 'PENDING'
                    """, Map.of("state", replacement.state().name(), "authorizationId", replacement.authorizationId().value()));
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
                .addValue("plannedExpiresAt", timestamp(authorization.decision().plannedExpiresAt()))
                .addValue("expiresAt", timestamp(authorization.expiresAt()))
                .addValue("failureCode", failureCode(authorization.decision().failureCode()))
                .addValue("version", authorization.version());
    }

    private static MapSqlParameterSource operationParameters(OperationState state, OperationDecision decision) {
        return new MapSqlParameterSource().addValue("state", state.name())
                .addValue("finalOutcome", decision.outcome().name())
                .addValue("effectiveAt", timestamp(decision.effectiveAt()))
                .addValue("failureCode", failureCode(decision.failureCode()));
    }

    private static Authorization mapAuthorization(ResultSet resultSet, int rowNumber) throws SQLException {
        try {
            AuthorizationId authorizationId = new AuthorizationId(resultSet.getObject("id", UUID.class));
            Instant effectiveAt = instant(resultSet, "effective_at");
            Instant acceptedAt = instant(resultSet, "accepted_at");
            if (acceptedAt == null || acceptedAt.isAfter(effectiveAt)) {
                throw new IllegalArgumentException("Authorization lacks acceptance evidence");
            }
            AuthorizationDecision decision = new AuthorizationDecision(
                    AuthorizationOutcome.valueOf(resultSet.getString("final_outcome")), effectiveAt,
                    instant(resultSet, "planned_expires_at"), failureCode(resultSet.getString("failure_code")));
            return new Authorization(authorizationId,
                    new PaymentMethodId(resultSet.getObject("method_id", UUID.class)), resultSet.getString("merchant_id"),
                    new MerchantAttemptId(resultSet.getObject("merchant_attempt_id", UUID.class)),
                    new Money(resultSet.getLong("amount"), Money.Currency.valueOf(resultSet.getString("currency"))),
                    AuthorizationState.valueOf(resultSet.getString("state")), decision, instant(resultSet, "expires_at"),
                    resultSet.getLong("version"), mapVoid(resultSet, authorizationId), mapCapture(resultSet, authorizationId));
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Stored authorization is invalid");
        }
    }

    private static Capture mapCapture(ResultSet resultSet, AuthorizationId authorizationId) throws SQLException {
        UUID captureId = resultSet.getObject("capture_id", UUID.class);
        if (captureId == null) {
            return null;
        }
        return new Capture(new CaptureId(captureId), authorizationId,
                new Money(resultSet.getLong("capture_amount"),
                        Money.Currency.valueOf(resultSet.getString("capture_currency"))),
                OperationState.valueOf(resultSet.getString("capture_state")), instant(resultSet, "capture_accepted_at"),
                new OperationDecision(OperationOutcome.valueOf(resultSet.getString("capture_outcome")),
                        instant(resultSet, "capture_effective_at"), failureCode(resultSet.getString("capture_failure_code"))));
    }

    private static AuthorizationVoid mapVoid(ResultSet resultSet, AuthorizationId authorizationId) throws SQLException {
        if (resultSet.getObject("void_id", UUID.class) == null) {
            return null;
        }
        return new AuthorizationVoid(authorizationId, OperationState.valueOf(resultSet.getString("void_state")),
                new OperationDecision(OperationOutcome.valueOf(resultSet.getString("void_outcome")),
                        instant(resultSet, "void_effective_at"), failureCode(resultSet.getString("void_failure_code"))));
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
        return value == null ? null : FailureCode.valueOf(value);
    }

    private void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Authorization writes require transaction");
        }
        String isolation = jdbcTemplate.getJdbcTemplate().queryForObject(
                "SELECT current_setting('transaction_isolation')", String.class);
        if (!Objects.equals(isolation, "read committed")) {
            throw new IllegalStateException("Authorization writes require READ COMMITTED");
        }
    }
}
