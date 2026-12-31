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
    Instant plannedExpiresAt,
    FailureCode failureCode
) {
    public AuthorizationDecision(AuthorizationOutcome outcome, Instant effectiveAt, Instant plannedExpiresAt,
            FailureCode failureCode) {
        this.outcome = outcome;
        this.effectiveAt = effectiveAt;
        this.plannedExpiresAt = plannedExpiresAt;
        this.failureCode = failureCode;
        DomainValidator.validate(this);
        if ((outcome == AuthorizationOutcome.AUTHORIZED && (failureCode != null
                || plannedExpiresAt == null || !plannedExpiresAt.isAfter(effectiveAt)))
                || (outcome == AuthorizationOutcome.DECLINED
                && (failureCode != FailureCode.DECLINED || plannedExpiresAt != null))) {
            throw new IllegalArgumentException("Authorization outcome and expiry or failure code conflict");
        }
    }

    public static AuthorizationDecision authorized(Instant effectiveAt, Duration validity) {
        if (effectiveAt == null || validity == null || validity.isNegative() || validity.isZero()) {
            throw new IllegalArgumentException("Authorization validity must be positive");
        }
        return new AuthorizationDecision(AuthorizationOutcome.AUTHORIZED, effectiveAt,
                effectiveAt.plus(validity), null);
    }
}
