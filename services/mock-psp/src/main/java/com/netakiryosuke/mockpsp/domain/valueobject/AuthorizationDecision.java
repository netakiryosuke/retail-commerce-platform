package com.netakiryosuke.mockpsp.domain.valueobject;

import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.time.Instant;

public record AuthorizationDecision(
    @NotNull
    AuthorizationOutcome outcome,
    @NotNull
    Instant effectiveAt,
    Duration validity,
    FailureCode failureCode
) {
    public AuthorizationDecision(AuthorizationOutcome outcome, Instant effectiveAt, Duration validity,
            FailureCode failureCode) {
        this.outcome = outcome;
        this.effectiveAt = effectiveAt;
        this.validity = validity;
        this.failureCode = failureCode;
        DomainValidator.validate(this);
        if ((outcome == AuthorizationOutcome.AUTHORIZED && (failureCode != null
                || validity == null || validity.isNegative() || validity.isZero()))
                || (outcome == AuthorizationOutcome.DECLINED && (failureCode != FailureCode.DECLINED || validity != null))) {
            throw new IllegalArgumentException("Authorization outcome and expiry or failure code conflict");
        }
        if (validity != null) {
            plannedExpiry();
        }
    }

    public Instant plannedExpiry() {
        return validity == null ? null : effectiveAt.plus(validity);
    }
}
