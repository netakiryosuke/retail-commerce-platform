package com.netakiryosuke.mockpsp.domain.valueobject;

import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

public record OperationDecision(
    @NotNull
    OperationOutcome outcome,
    @NotNull
    Instant effectiveAt,
    FailureCode failureCode
) {
    public OperationDecision(OperationOutcome outcome, Instant effectiveAt, FailureCode failureCode) {
        this.outcome = outcome;
        this.effectiveAt = effectiveAt;
        this.failureCode = failureCode;
        DomainValidator.validate(this);
        if ((outcome == OperationOutcome.SUCCEEDED && failureCode != null)
                || (outcome == OperationOutcome.FAILED && failureCode != FailureCode.OPERATION_FAILED)) {
            throw new IllegalArgumentException("Operation outcome and failure code conflict");
        }
    }

    public OperationState effectiveStateAt(Instant now) {
        if (now.isBefore(effectiveAt)) {
            return OperationState.PENDING;
        }
        return outcome == OperationOutcome.SUCCEEDED ? OperationState.SUCCEEDED : OperationState.FAILED;
    }

    public boolean permitsState(OperationState state) {
        return state == OperationState.PENDING
                || (state == OperationState.SUCCEEDED && outcome == OperationOutcome.SUCCEEDED)
                || (state == OperationState.FAILED && outcome == OperationOutcome.FAILED);
    }
}
