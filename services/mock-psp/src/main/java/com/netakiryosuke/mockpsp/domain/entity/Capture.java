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
    @Valid
    OperationDecision decision
) {
    public Capture(CaptureId id, AuthorizationId authorizationId, Money amount,
            OperationState state, OperationDecision decision) {
        this.id = id;
        this.authorizationId = authorizationId;
        this.amount = amount;
        this.state = state;
        this.decision = decision;
        DomainValidator.validate(this);
        if (!decision.permitsState(state)) {
            throw new IllegalArgumentException("Capture state conflicts with fixed outcome");
        }
    }

    Capture resolve(Instant now) {
        if (state != OperationState.PENDING) {
            return this;
        }
        OperationState resolved = decision.effectiveStateAt(now);
        return resolved == state ? this : new Capture(id, authorizationId, amount, resolved, decision);
    }

    public Instant completedAt() {
        return state == OperationState.PENDING ? null : decision.effectiveAt();
    }

    public FailureCode failureCode() {
        return state == OperationState.FAILED ? decision.failureCode() : null;
    }
}
