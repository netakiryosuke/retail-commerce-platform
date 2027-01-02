package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import com.netakiryosuke.ec.domain.valueobject.PaymentAttemptOperation;
import com.netakiryosuke.ec.domain.valueobject.PaymentAttemptState;
import com.netakiryosuke.ec.domain.valueobject.PointReservationDecision;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public record PaymentAttempt(
        @NotNull
        UUID id,
        @NotNull
        UUID checkoutId,
        @NotNull
        UUID orderCandidateId,
        @NotNull
        PaymentAttemptState state,
        @NotNull
        UUID quoteId,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long quoteVersion,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long chargeYen,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long points,
        UUID paymentMethodId,
        UUID pspAuthorizationId,
        UUID pointReservationId,
        @NotNull
        PointReservationDecision pointReservationDecision,
        @NotNull
        Map<@NotNull PaymentAttemptOperation, @NotBlank String> externalOperationKeys,
        UUID processLeaseId,
        Instant processLeaseUntil,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long version,
        @NotNull
        Instant createdAt
) {
    public PaymentAttempt(UUID id, UUID checkoutId, UUID orderCandidateId, PaymentAttemptState state,
            UUID quoteId, long quoteVersion, long chargeYen, long points, UUID paymentMethodId,
            UUID pspAuthorizationId, UUID pointReservationId, PointReservationDecision pointReservationDecision,
            Map<PaymentAttemptOperation, String> externalOperationKeys, UUID processLeaseId,
            Instant processLeaseUntil, long version, Instant createdAt) {
        this.id = id;
        this.checkoutId = checkoutId;
        this.orderCandidateId = orderCandidateId;
        this.state = state;
        this.quoteId = quoteId;
        this.quoteVersion = quoteVersion;
        this.chargeYen = chargeYen;
        this.points = points;
        this.paymentMethodId = paymentMethodId;
        this.pspAuthorizationId = pspAuthorizationId;
        this.pointReservationId = pointReservationId;
        this.pointReservationDecision = pointReservationDecision;
        this.externalOperationKeys = externalOperationKeys == null ? null
                : Collections.unmodifiableMap(new HashMap<>(externalOperationKeys));
        this.processLeaseId = processLeaseId;
        this.processLeaseUntil = processLeaseUntil;
        this.version = version;
        this.createdAt = createdAt;
        DomainValidator.validate(this);
        validatePayment();
        validateOperationKeys();
        if ((processLeaseId == null) != (processLeaseUntil == null)
                || (processLeaseUntil != null && !processLeaseUntil.isAfter(createdAt))
                || (state.isTerminal() && processLeaseId != null)) {
            throw new IllegalArgumentException("Payment attempt lease is inconsistent");
        }
    }

    public static PaymentAttempt start(UUID id, UUID checkoutId, UUID orderCandidateId, UUID quoteId,
            long quoteVersion, long chargeYen, long points, UUID paymentMethodId,
            Map<PaymentAttemptOperation, String> externalOperationKeys, Instant createdAt) {
        if (id == null || id.version() != 7 || id.variant() != 2
                || orderCandidateId == null || orderCandidateId.version() != 7 || orderCandidateId.variant() != 2) {
            throw new IllegalArgumentException("Invalid generated payment attempt or order identifier");
        }
        return new PaymentAttempt(id, checkoutId, orderCandidateId, PaymentAttemptState.AUTHORIZE_PENDING,
                quoteId, quoteVersion, chargeYen, points, paymentMethodId, null, null,
                points == 0 ? PointReservationDecision.NOT_REQUIRED : PointReservationDecision.RESERVATION_ALLOWED,
                externalOperationKeys, null, null, 0, createdAt);
    }

    public UUID orderId() {
        return state == PaymentAttemptState.ACCEPTED ? orderCandidateId : null;
    }

    public PaymentAttempt acquireLease(UUID leaseId, Instant now, Instant leaseUntil, long expectedVersion) {
        requireVersion(expectedVersion);
        if (state.isTerminal() || leaseId == null || now == null || leaseUntil == null
                || now.isBefore(createdAt) || !leaseUntil.isAfter(now)
                || (processLeaseId != null && (processLeaseUntil.isAfter(now) || processLeaseId.equals(leaseId)))) {
            throw new IllegalStateException("Payment attempt lease cannot be acquired");
        }
        return updated(state, pspAuthorizationId, pointReservationId, pointReservationDecision, leaseId, leaseUntil);
    }

    public PaymentAttempt releaseLease(UUID leaseId, Instant now, long expectedVersion) {
        requireCurrentLease(leaseId, now, expectedVersion);
        return updated(state, pspAuthorizationId, pointReservationId, pointReservationDecision, null, null);
    }

    /** 同じ試行の固定予約キーの結果に限る。非成立決定後の遅延成功も補償対象として保存する。 */
    public PaymentAttempt recordPointReservation(UUID reservationId, UUID leaseId, Instant now, long expectedVersion) {
        requireCurrentLease(leaseId, now, expectedVersion);
        if (!isAwaitingAuthorization() && state != PaymentAttemptState.VOID_PENDING
                || points == 0 || reservationId == null
                || (pointReservationId != null && !pointReservationId.equals(reservationId))) {
            throw new IllegalStateException("Point reservation result conflicts");
        }
        return updated(state, pspAuthorizationId, reservationId, pointReservationDecision,
                processLeaseId, processLeaseUntil);
    }

    /** 結果不明は失敗ではない。固定操作キーで回復する。 */
    public PaymentAttempt markUnknown(UUID leaseId, Instant now, long expectedVersion) {
        requireCurrentLease(leaseId, now, expectedVersion);
        if (!isAwaitingAuthorization()) {
            throw new IllegalStateException("Payment attempt authorization is not pending");
        }
        return updated(PaymentAttemptState.UNKNOWN, null, pointReservationId, pointReservationDecision,
                processLeaseId, processLeaseUntil);
    }

    /** 既存の固定キー・金額に対応するPSPの成功結果を記録する。 */
    public PaymentAttempt recordAuthorization(UUID authorizationId, UUID leaseId, Instant now, long expectedVersion) {
        requireCurrentLease(leaseId, now, expectedVersion);
        if (chargeYen == 0 || authorizationId == null
                || (!isAwaitingAuthorization() && state != PaymentAttemptState.VOID_PENDING)
                || (pspAuthorizationId != null && !pspAuthorizationId.equals(authorizationId))) {
            throw new IllegalStateException("Payment attempt authorization result conflicts");
        }
        if (state == PaymentAttemptState.VOID_PENDING) {
            return updated(state, authorizationId, pointReservationId, pointReservationDecision,
                    processLeaseId, processLeaseUntil);
        }
        requirePointReservation();
        return updated(PaymentAttemptState.AUTHORIZED, authorizationId, pointReservationId,
                pointReservationDecision, processLeaseId, processLeaseUntil);
    }

    public PaymentAttempt confirmNoCardCharge(UUID leaseId, Instant now, long expectedVersion) {
        requireCurrentLease(leaseId, now, expectedVersion);
        if (!isAwaitingAuthorization() || chargeYen != 0) {
            throw new IllegalStateException("Card charge is required or attempt is not pending");
        }
        requirePointReservation();
        return updated(PaymentAttemptState.AUTHORIZED, null, pointReservationId, pointReservationDecision,
                processLeaseId, processLeaseUntil);
    }

    public PaymentAttempt beginFinalizing(UUID leaseId, Instant now, long expectedVersion) {
        requireCurrentLease(leaseId, now, expectedVersion);
        if (state != PaymentAttemptState.AUTHORIZED) {
            throw new IllegalStateException("Payment attempt is not authorized");
        }
        return updated(PaymentAttemptState.FINALIZING, pspAuthorizationId, pointReservationId,
                pointReservationDecision, processLeaseId, processLeaseUntil);
    }

    /** 正式引当成功、Checkout期限・受付・未成立を再確認したOrder成立TXで呼ぶ。 */
    public PaymentAttempt accept(UUID leaseId, Instant now, long expectedVersion) {
        requireCurrentLease(leaseId, now, expectedVersion);
        if (state != PaymentAttemptState.FINALIZING) {
            throw new IllegalStateException("Payment attempt is not finalizing");
        }
        PointReservationDecision decision = points == 0 ? pointReservationDecision
                : pointReservationDecision.decideOrderAcceptanceForPointReservation();
        return updated(PaymentAttemptState.ACCEPTED, pspAuthorizationId, pointReservationId, decision, null, null);
    }

    /**
     * 既に成立していないことを正本・Checkout・受付と同じTXで確認し、
     * 非成立決定を永続化してから外部補償を開始する。
     */
    public PaymentAttempt decideNonAcceptance(UUID leaseId, Instant now, long expectedVersion) {
        requireCurrentLease(leaseId, now, expectedVersion);
        if (state == PaymentAttemptState.VOID_PENDING) {
            throw new IllegalStateException("Payment attempt non-acceptance already decided");
        }
        PointReservationDecision decision = points == 0 ? pointReservationDecision
                : pointReservationDecision.decideNonAcceptanceForPointReservation();
        return updated(PaymentAttemptState.VOID_PENDING, pspAuthorizationId, pointReservationId, decision,
                processLeaseId, processLeaseUntil);
    }

    /** 外部操作が未実行または拒否と確定し、必要な補償も全て確定した後に限る。 */
    public PaymentAttempt completeFailure(UUID leaseId, Instant now, long expectedVersion) {
        requireCompensating(leaseId, now, expectedVersion);
        if (pspAuthorizationId != null) {
            throw new IllegalStateException("Confirmed authorization must be voided");
        }
        return updated(PaymentAttemptState.FAILED, null, pointReservationId, pointReservationDecision, null, null);
    }

    /** PSP取消および必要な全補償が確定した後に限る。 */
    public PaymentAttempt completeVoid(UUID leaseId, Instant now, long expectedVersion) {
        requireCompensating(leaseId, now, expectedVersion);
        if (pspAuthorizationId == null) {
            throw new IllegalStateException("No confirmed authorization to void");
        }
        return updated(PaymentAttemptState.VOIDED, pspAuthorizationId, pointReservationId,
                pointReservationDecision, null, null);
    }

    private void requireCompensating(UUID leaseId, Instant now, long expectedVersion) {
        requireCurrentLease(leaseId, now, expectedVersion);
        if (state != PaymentAttemptState.VOID_PENDING) {
            throw new IllegalStateException("Payment attempt compensation is not pending");
        }
    }

    private boolean isAwaitingAuthorization() {
        return state == PaymentAttemptState.AUTHORIZE_PENDING || state == PaymentAttemptState.UNKNOWN;
    }

    private void requirePointReservation() {
        if (points > 0 && pointReservationId == null) {
            throw new IllegalStateException("Point reservation is not confirmed");
        }
    }

    private void requireVersion(long expectedVersion) {
        if (version != expectedVersion) {
            throw new IllegalStateException("Payment attempt version conflicts");
        }
    }

    private void requireCurrentLease(UUID leaseId, Instant now, long expectedVersion) {
        requireVersion(expectedVersion);
        if (state.isTerminal() || leaseId == null || !leaseId.equals(processLeaseId) || now == null
                || now.isBefore(createdAt) || !now.isBefore(processLeaseUntil)) {
            throw new IllegalStateException("Payment attempt lease conflicts");
        }
    }

    private PaymentAttempt updated(PaymentAttemptState nextState, UUID authorizationId, UUID reservationId,
            PointReservationDecision decision, UUID leaseId, Instant leaseUntil) {
        return new PaymentAttempt(id, checkoutId, orderCandidateId, nextState, quoteId, quoteVersion,
                chargeYen, points, paymentMethodId, authorizationId, reservationId, decision,
                externalOperationKeys, leaseId, leaseUntil, Math.incrementExact(version), createdAt);
    }

    private void validatePayment() {
        if ((chargeYen == 0) != (paymentMethodId == null)
                || (chargeYen == 0 && pspAuthorizationId != null)
                || (points == 0 && pointReservationId != null)
                || (points == 0) != (pointReservationDecision == PointReservationDecision.NOT_REQUIRED)) {
            throw new IllegalArgumentException("Payment attempt payment references are inconsistent");
        }
        boolean successful = state == PaymentAttemptState.AUTHORIZED || state == PaymentAttemptState.FINALIZING
                || state == PaymentAttemptState.ACCEPTED;
        if ((successful && ((chargeYen > 0 && pspAuthorizationId == null)
                || (points > 0 && pointReservationId == null)))
                || (isAwaitingAuthorization() && pspAuthorizationId != null)
                || (state == PaymentAttemptState.FAILED && pspAuthorizationId != null)
                || (state == PaymentAttemptState.VOIDED && pspAuthorizationId == null)) {
            throw new IllegalArgumentException("Payment attempt state and result are inconsistent");
        }
        if (points > 0) {
            boolean nonAcceptance = state == PaymentAttemptState.VOID_PENDING
                    || state == PaymentAttemptState.VOIDED || state == PaymentAttemptState.FAILED;
            if (nonAcceptance && pointReservationDecision != PointReservationDecision.NON_ACCEPTANCE_DECIDED
                    || state == PaymentAttemptState.ACCEPTED
                    && pointReservationDecision != PointReservationDecision.ORDER_ACCEPTED
                    && pointReservationDecision != PointReservationDecision.ORDER_CANCELLATION_DECIDED
                    || !nonAcceptance && state != PaymentAttemptState.ACCEPTED
                    && pointReservationDecision != PointReservationDecision.RESERVATION_ALLOWED) {
                throw new IllegalArgumentException("Payment attempt point reservation decision conflicts");
            }
        }
    }

    private void validateOperationKeys() {
        for (Map.Entry<PaymentAttemptOperation, String> entry : externalOperationKeys.entrySet()) {
            String operationKey = entry.getValue();
            if (entry.getKey() == null || operationKey == null || operationKey.isBlank()
                    || operationKey.codePointCount(0, operationKey.length()) > 128
                    || operationKey.codePoints().anyMatch(codePoint -> codePoint == 0
                    || (codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE))) {
                throw new IllegalArgumentException("Payment attempt operation key is invalid");
            }
        }
        if (!externalOperationKeys.containsKey(PaymentAttemptOperation.COMMIT_INVENTORY)
                || !externalOperationKeys.containsKey(PaymentAttemptOperation.RELEASE_INVENTORY)
                || chargeYen > 0 && (!externalOperationKeys.containsKey(PaymentAttemptOperation.AUTHORIZE)
                        || !externalOperationKeys.containsKey(PaymentAttemptOperation.VOID_AUTHORIZATION))
                || points > 0 && (!externalOperationKeys.containsKey(PaymentAttemptOperation.RESERVE_POINTS)
                        || !externalOperationKeys.containsKey(PaymentAttemptOperation.RELEASE_POINTS))) {
            throw new IllegalArgumentException("Required payment attempt operation key is missing");
        }
    }

    @Override
    public String toString() {
        return "PaymentAttempt[redacted]";
    }
}
