package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.application.port.AuthorizationPersistencePort;
import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.entity.AuthorizationAcceptance;
import com.netakiryosuke.mockpsp.domain.entity.AuthorizationVoid;
import com.netakiryosuke.mockpsp.domain.entity.Capture;
import com.netakiryosuke.mockpsp.domain.entity.MockVerification;
import com.netakiryosuke.mockpsp.domain.entity.PaymentCustomer;
import com.netakiryosuke.mockpsp.domain.entity.PaymentMethod;
import com.netakiryosuke.mockpsp.domain.entity.PspOperation;
import com.netakiryosuke.mockpsp.domain.repository.AuthorizationRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationState;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationState;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodState;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
import com.netakiryosuke.mockpsp.domain.valueobject.VerificationId;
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
public class JdbcAuthorizationRepository implements AuthorizationRepository, AuthorizationPersistencePort {
    private final NamedParameterJdbcTemplate jdbcTemplate;

    public JdbcAuthorizationRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<Authorization> findByMerchantIdAndId(String merchantId, AuthorizationId authorizationId) {
        return jdbcTemplate.query("""
                SELECT authorization_row.id, authorization_row.method_id, authorization_row.merchant_id,
                       authorization_row.merchant_attempt_id, authorization_row.amount, authorization_row.currency,
                       authorization_row.state, authorization_row.final_outcome, authorization_row.effective_at,
                       authorization_row.planned_expires_at, authorization_row.expires_at,
                       authorization_row.failure_code, authorization_row.version, acceptance.created_at AS accepted_at,
                       void_row.authorization_id AS void_id, void_row.state AS void_state,
                       void_row.final_outcome AS void_outcome, void_row.effective_at AS void_effective_at,
                       void_row.failure_code AS void_failure_code, void_operation.created_at AS void_accepted_at,
                       capture_row.id AS capture_id, capture_row.amount AS capture_amount,
                       capture_row.currency AS capture_currency, capture_row.state AS capture_state,
                       capture_row.final_outcome AS capture_outcome, capture_row.effective_at AS capture_effective_at,
                       capture_row.failure_code AS capture_failure_code, capture_operation.created_at AS capture_accepted_at
                FROM mock_psp.authorizations AS authorization_row
                INNER JOIN mock_psp.payment_methods AS payment_method_row ON payment_method_row.id = authorization_row.method_id
                INNER JOIN mock_psp.payment_customers AS payment_customer_row
                    ON payment_customer_row.id = payment_method_row.customer_id
                    AND payment_customer_row.merchant_id = authorization_row.merchant_id
                LEFT JOIN mock_psp.psp_operations AS acceptance
                    ON acceptance.merchant_id = authorization_row.merchant_id AND acceptance.operation = 'AUTHORIZE'
                    AND acceptance.result_ref = CAST(authorization_row.id AS TEXT)
                LEFT JOIN mock_psp.authorization_voids AS void_row ON void_row.authorization_id = authorization_row.id
                LEFT JOIN mock_psp.psp_operations AS void_operation
                    ON void_operation.merchant_id = authorization_row.merchant_id AND void_operation.operation = 'VOID'
                    AND void_operation.result_ref = CAST(authorization_row.id AS TEXT)
                LEFT JOIN mock_psp.captures AS capture_row ON capture_row.authorization_id = authorization_row.id
                LEFT JOIN mock_psp.psp_operations AS capture_operation
                    ON capture_operation.merchant_id = authorization_row.merchant_id AND capture_operation.operation = 'CAPTURE'
                    AND capture_operation.result_ref = CAST(capture_row.id AS TEXT)
                WHERE authorization_row.merchant_id = :merchantId AND authorization_row.id = :authorizationId
                """, Map.of("merchantId", merchantId, "authorizationId", authorizationId.value()),
                JdbcAuthorizationRepository::mapAuthorization).stream().findFirst();
    }

    @Override
    public Optional<Authorization> findByMerchantIdAndMerchantAttemptId(String merchantId, MerchantAttemptId merchantAttemptId) {
        return jdbcTemplate.queryForList("""
                SELECT id FROM mock_psp.authorizations
                WHERE merchant_id = :merchantId AND merchant_attempt_id = :merchantAttemptId
                """, Map.of("merchantId", merchantId, "merchantAttemptId", merchantAttemptId.value()), UUID.class)
                .stream().findFirst().flatMap(id -> findByMerchantIdAndId(merchantId, new AuthorizationId(id)));
    }

    @Override
    public Optional<Authorization> findForUpdateByMerchantIdAndId(String merchantId, AuthorizationId authorizationId) {
        requireTransaction();
        List<UUID> locked = jdbcTemplate.queryForList("""
                SELECT id FROM mock_psp.authorizations
                WHERE merchant_id = :merchantId AND id = :authorizationId FOR UPDATE
                """, Map.of("merchantId", merchantId, "authorizationId", authorizationId.value()), UUID.class);
        return locked.isEmpty() ? Optional.empty() : findByMerchantIdAndId(merchantId, authorizationId);
    }

    @Override
    public void insert(AuthorizationAcceptance acceptance, PspOperation authorizationOperation) {
        requireTransaction();
        Authorization authorization = acceptance.authorization();
        requireOperation(authorizationOperation, authorization.merchantId(), PspOperationType.AUTHORIZE,
                authorization.id().value(), acceptance.acceptedAt());
        MapSqlParameterSource parameters = authorizationParameters(authorization);
        timestamp(authorizationOperation.createdAt());
        PaymentCustomer paymentCustomer = lockActivePaymentCustomer(authorization);
        MockVerification verification = lockVerification(acceptance.consumedVerification(), authorization.paymentMethodId());
        // 受付結果を呼出側の再構築値で信用せず、同じロック下にある正本から再導出する。
        AuthorizationAcceptance expected = Authorization.accept(authorization.id(), paymentCustomer,
                authorization.merchantId(), authorization.paymentMethodId(), authorization.merchantAttemptId(),
                authorization.amount(), verification, authorization.decision(), acceptance.acceptedAt());
        if (!expected.equals(acceptance)) {
            throw new IllegalArgumentException("Authorization acceptance differs from stored domain state");
        }
        consumeVerification(expected.consumedVerification(), expected.acceptedAt());
        int inserted = jdbcTemplate.update("""
                INSERT INTO mock_psp.authorizations
                    (id, method_id, merchant_id, merchant_attempt_id, amount, currency, state, final_outcome,
                     effective_at, planned_expires_at, expires_at, failure_code, version)
                VALUES (:authorizationId, :paymentMethodId, :merchantId, :merchantAttemptId, :amount, :currency,
                        :state, :finalOutcome, :effectiveAt, :plannedExpiresAt, :expiresAt, :failureCode, :version)
                """, parameters);
        if (inserted != 1) {
            throw new IllegalStateException("PSP write state conflict");
        }
        insertOperation(authorizationOperation);
    }

    private PaymentCustomer lockActivePaymentCustomer(Authorization authorization) {
        return jdbcTemplate.query("""
                SELECT payment_method_row.id AS method_id, payment_method_row.customer_id,
                       payment_method_row.mock_instrument_code, payment_method_row.state,
                       payment_method_row.brand, payment_method_row.last_four, payment_method_row.created_at,
                       payment_customer_row.merchant_id, payment_customer_row.merchant_reference
                FROM mock_psp.payment_methods AS payment_method_row
                INNER JOIN mock_psp.payment_customers AS payment_customer_row ON payment_customer_row.id = payment_method_row.customer_id
                WHERE payment_method_row.id = :paymentMethodId AND payment_customer_row.merchant_id = :merchantId
                    AND payment_method_row.state = 'ACTIVE'
                FOR UPDATE OF payment_method_row
                """, Map.of("paymentMethodId", authorization.paymentMethodId().value(),
                        "merchantId", authorization.merchantId()), JdbcAuthorizationRepository::mapPaymentCustomer)
                .stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("Payment method not active or not owned by merchant"));
    }

    private MockVerification lockVerification(MockVerification requested, PaymentMethodId paymentMethodId) {
        return jdbcTemplate.query("""
                SELECT id, token_digest, key_version, method_id, expires_at, used_at
                FROM mock_psp.mock_verifications
                WHERE id = :verificationId AND method_id = :paymentMethodId
                FOR UPDATE
                """, Map.of("verificationId", requested.id().value(), "paymentMethodId", paymentMethodId.value()),
                JdbcAuthorizationRepository::mapVerification).stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("Verification is unavailable"));
    }

    private static PaymentCustomer mapPaymentCustomer(ResultSet resultSet, int rowNumber) throws SQLException {
        try {
            PaymentCustomerId paymentCustomerId = new PaymentCustomerId(resultSet.getObject("customer_id", UUID.class));
            PaymentMethod paymentMethod = new PaymentMethod(new PaymentMethodId(resultSet.getObject("method_id", UUID.class)),
                    paymentCustomerId, PspStoredValues.enumValue(MockInstrumentCode.class, resultSet.getString("mock_instrument_code")),
                    PspStoredValues.enumValue(PaymentMethodState.class, resultSet.getString("state")),
                    resultSet.getString("brand"), resultSet.getString("last_four"), instant(resultSet, "created_at"));
            return new PaymentCustomer(paymentCustomerId, resultSet.getString("merchant_id"),
                    new MerchantCustomerReference(resultSet.getObject("merchant_reference", UUID.class)), List.of(paymentMethod));
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Stored payment method is invalid", exception);
        }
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
    public void update(Authorization authorization, long expectedVersion, Instant observedAt) {
        updateAuthorization(authorization, expectedVersion, observedAt, null);
    }

    @Override
    public void update(Authorization authorization, long expectedVersion, Instant observedAt, PspOperation newOperation) {
        updateAuthorization(authorization, expectedVersion, observedAt, Objects.requireNonNull(newOperation));
    }

    private void updateAuthorization(Authorization authorization, long expectedVersion, Instant observedAt,
            PspOperation newOperation) {
        requireTransaction();
        Authorization current = findForUpdateByMerchantIdAndId(authorization.merchantId(), authorization.id())
                .orElseThrow(() -> new IllegalStateException("Authorization not found"));
        validateUpdate(current, authorization, expectedVersion, observedAt, newOperation);
        MapSqlParameterSource parameters = authorizationParameters(authorization).addValue("expectedVersion", expectedVersion);
        if (newOperation != null) {
            timestamp(newOperation.createdAt());
        }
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
        if (newOperation != null) {
            insertOperation(newOperation);
        }
    }

    private static void validateUpdate(Authorization current, Authorization replacement, long expectedVersion,
            Instant observedAt, PspOperation newOperation) {
        if (current.version() != expectedVersion || replacement.version() <= expectedVersion) {
            throw new IllegalStateException("Authorization version conflict");
        }
        boolean newCapture = current.capture() == null && replacement.capture() != null;
        boolean newVoid = current.authorizationVoid() == null && replacement.authorizationVoid() != null;
        if ((newCapture && newVoid) || (newOperation != null) != (newCapture || newVoid)) {
            throw new IllegalStateException("Operation history and authorization change conflict");
        }
        Authorization expected;
        if (newCapture) {
            Capture capture = replacement.capture();
            PspOperation operation = Objects.requireNonNull(newOperation);
            requireOperation(operation, current.merchantId(), PspOperationType.CAPTURE,
                    capture.id().value(), observedAt);
            expected = current.beginCapture(capture.id(), capture.amount(), capture.decision(), observedAt);
        } else if (newVoid) {
            PspOperation operation = Objects.requireNonNull(newOperation);
            requireOperation(operation, current.merchantId(), PspOperationType.VOID,
                    current.id().value(), observedAt);
            expected = current.beginVoid(replacement.authorizationVoid().decision(), observedAt);
        } else {
            expected = current.resolve(observedAt);
        }
        if (!expected.equals(replacement)) {
            throw new IllegalStateException("Authorization replacement is not a valid domain transition");
        }
    }

    private static void requireOperation(PspOperation operation, String merchantId,
            PspOperationType operationType, UUID resultId, Instant acceptedAt) {
        PspOperation expected = new PspOperation(merchantId, operationType, operation.keyHash(),
                operation.inputHash(), resultId, acceptedAt);
        if (!expected.equals(operation)) {
            throw new IllegalArgumentException("PSP operation does not match its authorization");
        }
    }

    private void insertOperation(PspOperation operation) {
        int inserted = jdbcTemplate.update("""
                INSERT INTO mock_psp.psp_operations (merchant_id, operation, key_hash, input_hash, result_ref, created_at)
                VALUES (:merchantId, :operation, :keyHash, :inputHash, :resultReference, :createdAt)
                """, Map.of("merchantId", operation.merchantId(), "operation", operation.operation().name(),
                "keyHash", operation.keyHash().value(), "inputHash", operation.inputHash().value(),
                "resultReference", operation.resultId().toString(), "createdAt", timestamp(operation.createdAt())));
        if (inserted != 1) {
            throw new IllegalStateException("PSP write state conflict");
        }
    }

    private void saveCapture(Capture current, Capture replacement) {
        if (replacement == null) {
            return;
        }
        if (current == null) {
            int inserted = jdbcTemplate.update("""
                    INSERT INTO mock_psp.captures
                        (id, authorization_id, amount, currency, state, final_outcome, effective_at, failure_code)
                    VALUES (:captureId, :authorizationId, :amount, :currency, :state, :finalOutcome,
                            :effectiveAt, :failureCode)
                    """, operationParameters(replacement.state(), replacement.decision())
                            .addValue("captureId", replacement.id().value())
                            .addValue("authorizationId", replacement.authorizationId().value())
                            .addValue("amount", replacement.amount().amount())
                            .addValue("currency", replacement.amount().currency().name()));
            if (inserted != 1) {
                throw new IllegalStateException("PSP write state conflict");
            }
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
            int inserted = jdbcTemplate.update("""
                    INSERT INTO mock_psp.authorization_voids
                        (authorization_id, state, final_outcome, effective_at, failure_code)
                    VALUES (:authorizationId, :state, :finalOutcome, :effectiveAt, :failureCode)
                    """, operationParameters(replacement.state(), replacement.decision())
                            .addValue("authorizationId", replacement.authorizationId().value()));
            if (inserted != 1) {
                throw new IllegalStateException("PSP write state conflict");
            }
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
