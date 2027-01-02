package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.PaymentAttempt;
import com.netakiryosuke.ec.domain.repository.PaymentAttemptRepository;
import com.netakiryosuke.ec.domain.valueobject.PaymentAttemptOperation;
import com.netakiryosuke.ec.domain.valueobject.PaymentAttemptState;
import com.netakiryosuke.ec.domain.valueobject.PointReservationDecision;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class JdbcPaymentAttemptRepository implements PaymentAttemptRepository {
    private final JdbcClient jdbcClient;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    public JdbcPaymentAttemptRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public Optional<PaymentAttempt> findById(UUID attemptId) {
        return jdbcClient.sql("""
                SELECT
                    id,
                    checkout_id,
                    order_candidate_id,
                    state,
                    quote_id,
                    quote_version,
                    charge_yen,
                    points,
                    payment_method_id,
                    psp_authorization_id,
                    point_reservation_id,
                    point_reservation_decision,
                    external_operation_keys,
                    process_lease_id,
                    process_lease_until,
                    version,
                    created_at
                FROM ec.payment_attempts
                WHERE id = :attemptId
                """)
                .param("attemptId", attemptId)
                .query((row, rowNumber) -> {
                    OffsetDateTime leaseUntil = row.getObject("process_lease_until", OffsetDateTime.class);
                    return new PaymentAttempt(row.getObject("id", UUID.class),
                            row.getObject("checkout_id", UUID.class), row.getObject("order_candidate_id", UUID.class),
                            PaymentAttemptState.valueOf(row.getString("state")), row.getObject("quote_id", UUID.class),
                            row.getLong("quote_version"), row.getLong("charge_yen"), row.getLong("points"),
                            row.getObject("payment_method_id", UUID.class), row.getObject("psp_authorization_id", UUID.class),
                            row.getObject("point_reservation_id", UUID.class),
                            PointReservationDecision.valueOf(row.getString("point_reservation_decision")),
                            decodeOperationKeys(row.getString("external_operation_keys")),
                            row.getObject("process_lease_id", UUID.class), leaseUntil == null ? null : leaseUntil.toInstant(),
                            row.getLong("version"), row.getObject("created_at", OffsetDateTime.class).toInstant());
                })
                .optional();
    }

    @Override
    public Optional<PaymentAttempt> findByIdForUpdate(UUID attemptId) {
        requireWriteTransaction();
        return jdbcClient.sql("""
                SELECT id FROM ec.payment_attempts WHERE id = :attemptId FOR UPDATE
                """)
                .param("attemptId", attemptId)
                .query(UUID.class)
                .optional()
                .flatMap(this::findById);
    }

    @Override
    public PaymentAttempt save(PaymentAttempt paymentAttempt) {
        requireWriteTransaction();
        if (paymentAttempt.version() == 0) {
            PaymentAttempt initial = PaymentAttempt.start(paymentAttempt.id(), paymentAttempt.checkoutId(),
                    paymentAttempt.orderCandidateId(), paymentAttempt.quoteId(), paymentAttempt.quoteVersion(),
                    paymentAttempt.chargeYen(), paymentAttempt.points(), paymentAttempt.paymentMethodId(),
                    paymentAttempt.externalOperationKeys(), paymentAttempt.createdAt());
            if (!initial.equals(paymentAttempt)) {
                throw new IllegalStateException("New payment attempt must be pending");
            }
            insert(paymentAttempt);
            return findById(paymentAttempt.id()).orElseThrow();
        }

        PaymentAttempt current = findByIdForUpdate(paymentAttempt.id())
                .orElseThrow(() -> new OptimisticLockingFailureException("Payment attempt does not exist"));
        if (current.version() != paymentAttempt.version() - 1) {
            throw new OptimisticLockingFailureException("Payment attempt version conflict");
        }
        validateSnapshot(current, paymentAttempt);
        validateLeaseTransition(current, paymentAttempt);
        int updated = jdbcClient.sql("""
                UPDATE ec.payment_attempts
                SET state = :state,
                    psp_authorization_id = :pspAuthorizationId,
                    point_reservation_id = :pointReservationId,
                    point_reservation_decision = :pointReservationDecision,
                    process_lease_id = :processLeaseId,
                    process_lease_until = :processLeaseUntil,
                    version = :version
                WHERE id = :id
                  AND version = :expectedVersion
                  AND process_lease_id IS NOT DISTINCT FROM :expectedLeaseId
                  AND process_lease_until IS NOT DISTINCT FROM :expectedLeaseUntil
                """)
                .param("state", paymentAttempt.state().name())
                .param("pspAuthorizationId", paymentAttempt.pspAuthorizationId(), Types.OTHER)
                .param("pointReservationId", paymentAttempt.pointReservationId(), Types.OTHER)
                .param("pointReservationDecision", paymentAttempt.pointReservationDecision().name())
                .param("processLeaseId", paymentAttempt.processLeaseId(), Types.OTHER)
                .param("processLeaseUntil", paymentAttempt.processLeaseUntil() == null ? null
                        : paymentAttempt.processLeaseUntil().atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("version", paymentAttempt.version())
                .param("id", paymentAttempt.id())
                .param("expectedVersion", current.version())
                .param("expectedLeaseId", current.processLeaseId(), Types.OTHER)
                .param("expectedLeaseUntil", current.processLeaseUntil() == null ? null
                        : current.processLeaseUntil().atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        if (updated != 1) {
            throw new OptimisticLockingFailureException("Payment attempt version or lease conflict");
        }
        return findById(paymentAttempt.id()).orElseThrow();
    }

    private void insert(PaymentAttempt paymentAttempt) {
        int inserted = jdbcClient.sql("""
                INSERT INTO ec.payment_attempts (
                    id,
                    checkout_id,
                    order_candidate_id,
                    state,
                    quote_id,
                    quote_version,
                    charge_yen,
                    points,
                    payment_method_id,
                    psp_authorization_id,
                    point_reservation_id,
                    point_reservation_decision,
                    external_operation_keys,
                    process_lease_id,
                    process_lease_until,
                    version,
                    created_at
                ) VALUES (
                    :id,
                    :checkoutId,
                    :orderCandidateId,
                    :state,
                    :quoteId,
                    :quoteVersion,
                    :chargeYen,
                    :points,
                    :paymentMethodId,
                    :pspAuthorizationId,
                    :pointReservationId,
                    :pointReservationDecision,
                    CAST(:externalOperationKeys AS JSONB),
                    :processLeaseId,
                    :processLeaseUntil,
                    :version,
                    :createdAt
                )
                """)
                .param("id", paymentAttempt.id())
                .param("checkoutId", paymentAttempt.checkoutId())
                .param("orderCandidateId", paymentAttempt.orderCandidateId())
                .param("state", paymentAttempt.state().name())
                .param("quoteId", paymentAttempt.quoteId())
                .param("quoteVersion", paymentAttempt.quoteVersion())
                .param("chargeYen", paymentAttempt.chargeYen())
                .param("points", paymentAttempt.points())
                .param("paymentMethodId", paymentAttempt.paymentMethodId(), Types.OTHER)
                .param("pspAuthorizationId", paymentAttempt.pspAuthorizationId(), Types.OTHER)
                .param("pointReservationId", paymentAttempt.pointReservationId(), Types.OTHER)
                .param("pointReservationDecision", paymentAttempt.pointReservationDecision().name())
                .param("externalOperationKeys", jsonMapper.writeValueAsString(paymentAttempt.externalOperationKeys()))
                .param("processLeaseId", paymentAttempt.processLeaseId(), Types.OTHER)
                .param("processLeaseUntil", paymentAttempt.processLeaseUntil() == null ? null
                        : paymentAttempt.processLeaseUntil().atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("version", paymentAttempt.version())
                .param("createdAt", paymentAttempt.createdAt().atOffset(ZoneOffset.UTC))
                .update();
        if (inserted != 1) {
            throw new IllegalStateException("Payment attempt insert failed");
        }
    }

    private Map<PaymentAttemptOperation, String> decodeOperationKeys(String json) {
        JsonNode object = jsonMapper.readTree(json);
        if (!object.isObject()) {
            throw new IllegalStateException("Invalid payment attempt operation keys");
        }
        Map<PaymentAttemptOperation, String> keys = new EnumMap<>(PaymentAttemptOperation.class);
        for (Map.Entry<String, JsonNode> entry : object.properties()) {
            if (!entry.getValue().isString()) {
                throw new IllegalStateException("Invalid payment attempt operation key type");
            }
            PaymentAttemptOperation operation = Arrays.stream(PaymentAttemptOperation.values())
                    .filter(candidate -> Objects.equals(candidate.name(), entry.getKey()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("Invalid payment attempt operation"));
            keys.put(operation, entry.getValue().asString());
        }
        return keys;
    }

    private void validateSnapshot(PaymentAttempt current, PaymentAttempt updated) {
        if (!current.checkoutId().equals(updated.checkoutId())
                || !current.orderCandidateId().equals(updated.orderCandidateId())
                || !current.quoteId().equals(updated.quoteId())
                || current.quoteVersion() != updated.quoteVersion()
                || current.chargeYen() != updated.chargeYen()
                || current.points() != updated.points()
                || !Objects.equals(current.paymentMethodId(), updated.paymentMethodId())
                || !current.externalOperationKeys().equals(updated.externalOperationKeys())
                || !current.createdAt().equals(updated.createdAt())
                || (current.pspAuthorizationId() != null
                && !current.pspAuthorizationId().equals(updated.pspAuthorizationId()))
                || (current.pointReservationId() != null
                && !current.pointReservationId().equals(updated.pointReservationId()))) {
            throw new IllegalStateException("Payment attempt snapshot cannot change");
        }
        if (current.state().isTerminal()
                || (current.state() == PaymentAttemptState.VOID_PENDING
                && updated.state() != PaymentAttemptState.VOID_PENDING
                && updated.state() != PaymentAttemptState.VOIDED && updated.state() != PaymentAttemptState.FAILED)) {
            throw new IllegalStateException("Payment attempt terminal or non-acceptance state cannot change");
        }
    }

    private void validateLeaseTransition(PaymentAttempt current, PaymentAttempt updated) {
        boolean businessChanged = current.state() != updated.state()
                || !Objects.equals(current.pspAuthorizationId(), updated.pspAuthorizationId())
                || !Objects.equals(current.pointReservationId(), updated.pointReservationId())
                || current.pointReservationDecision() != updated.pointReservationDecision();
        if (businessChanged && (current.processLeaseId() == null
                || (!updated.state().isTerminal()
                && (!current.processLeaseId().equals(updated.processLeaseId())
                || !current.processLeaseUntil().equals(updated.processLeaseUntil()))))) {
            throw new IllegalStateException("Payment attempt business transition requires the previous lease");
        }
    }

    private static void requireWriteTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Payment attempt write or lock requires a write transaction");
        }
    }
}
