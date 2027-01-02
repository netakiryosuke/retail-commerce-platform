package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantRefundReference;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationState;
import com.netakiryosuke.mockpsp.domain.valueobject.RefundId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record Capture(
    @NotNull
    @Valid
    CaptureId id,
    @NotNull
    @Valid
    AuthorizationId authorizationId,
    @NotNull
    @Valid
    Money amount,
    @NotNull
    OperationState state,
    @NotNull
    Instant acceptedAt,
    @NotNull
    @Valid
    OperationDecision decision
) {
    public Capture(CaptureId id, AuthorizationId authorizationId, Money amount,
            OperationState state, Instant acceptedAt, OperationDecision decision) {
        this.id = id;
        this.authorizationId = authorizationId;
        this.amount = amount;
        this.state = state;
        this.acceptedAt = acceptedAt;
        this.decision = decision;
        DomainValidator.validate(this);
        if (!decision.permitsState(state) || decision.effectiveAt().isBefore(acceptedAt)) {
            throw new IllegalArgumentException("Capture state conflicts with fixed outcome");
        }
    }

    Capture resolve(Instant now) {
        if (state != OperationState.PENDING) {
            return this;
        }
        OperationState resolved = decision.effectiveStateAt(now);
        return resolved == state ? this : new Capture(id, authorizationId, amount, resolved, acceptedAt, decision);
    }

    public boolean canRefund(Money refundAmount, long succeededRefundAmount, long pendingRefundAmount) {
        Objects.requireNonNull(refundAmount);
        if (succeededRefundAmount < 0 || pendingRefundAmount < 0 || succeededRefundAmount > amount.amount()
                || pendingRefundAmount > amount.amount() - succeededRefundAmount) {
            throw new IllegalArgumentException("Invalid cumulative refund amounts");
        }
        return state == OperationState.SUCCEEDED
                && refundAmount.amount() <= amount.amount() - succeededRefundAmount - pendingRefundAmount;
    }

    public boolean canRefund(Money refundAmount, String merchantId, List<Refund> refunds, Instant now) {
        Objects.requireNonNull(refundAmount);
        Objects.requireNonNull(now);
        Objects.requireNonNull(merchantId);
        Objects.requireNonNull(refunds);
        Set<RefundId> ids = new HashSet<>();
        Set<MerchantRefundReference> references = new HashSet<>();
        long succeeded = 0;
        long pending = 0;
        for (Refund refund : refunds) {
            if (!id.equals(refund.captureId()) || !Objects.equals(merchantId, refund.merchantId())
                    || refund.amount().amount() > amount.amount()
                    || refund.decision().effectiveAt().isBefore(decision.effectiveAt())
                    || !ids.add(refund.id()) || !references.add(refund.merchantRefundReference())) {
                throw new IllegalArgumentException("Invalid refund history");
            }
            Refund effective = refund.resolve(now);
            if (effective.state() == OperationState.SUCCEEDED) {
                succeeded = Math.addExact(succeeded, effective.amount().amount());
            } else if (effective.state() == OperationState.PENDING) {
                pending = Math.addExact(pending, effective.amount().amount());
            }
        }
        return canRefund(refundAmount, succeeded, pending);
    }

    public Instant completedAt() {
        return state == OperationState.PENDING ? null : decision.effectiveAt();
    }

    public FailureCode failureCode() {
        return state == OperationState.FAILED ? decision.failureCode() : null;
    }
}
