package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationState;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.Objects;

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

    public Instant completedAt() {
        return state == OperationState.PENDING ? null : decision.effectiveAt();
    }

    public FailureCode failureCode() {
        return state == OperationState.FAILED ? decision.failureCode() : null;
    }
}
