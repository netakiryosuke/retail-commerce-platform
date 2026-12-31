package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationState;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

public record AuthorizationVoid(
    @NotNull
    @Valid
    AuthorizationId authorizationId,
    @NotNull
    OperationState state,
    @NotNull
    @Valid
    OperationDecision decision
) {
    public AuthorizationVoid(AuthorizationId authorizationId, OperationState state, OperationDecision decision) {
        this.authorizationId = authorizationId;
        this.state = state;
        this.decision = decision;
        DomainValidator.validate(this);
        if (!decision.permitsState(state)) {
            throw new IllegalArgumentException("Void state conflicts with fixed outcome");
        }
    }

    AuthorizationVoid resolve(Instant now) {
        if (state != OperationState.PENDING) {
            return this;
        }
        OperationState resolved = decision.effectiveStateAt(now);
        return resolved == state ? this : new AuthorizationVoid(authorizationId, resolved, decision);
    }

    public Instant completedAt() {
        return state == OperationState.PENDING ? null : decision.effectiveAt();
    }

    public FailureCode failureCode() {
        return state == OperationState.FAILED ? decision.failureCode() : null;
    }
}
