package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationState;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.Objects;

public record AuthorizationAcceptance(
    @NotNull
    @Valid
    Authorization authorization,
    @NotNull
    @Valid
    MockVerification consumedVerification,
    @NotNull
    Instant acceptedAt
) {
    public AuthorizationAcceptance(Authorization authorization, MockVerification consumedVerification,
            Instant acceptedAt) {
        this.authorization = authorization;
        this.consumedVerification = consumedVerification;
        this.acceptedAt = acceptedAt;
        DomainValidator.validate(this);
        boolean initialState = authorization.state() == AuthorizationState.PENDING
                || authorization.state() == AuthorizationState.AUTHORIZED
                || authorization.state() == AuthorizationState.DECLINED;
        if (!authorization.paymentMethodId().equals(consumedVerification.paymentMethodId())
                || !Objects.equals(acceptedAt, consumedVerification.usedAt())
                || authorization.decision().effectiveAt().isBefore(acceptedAt)
                || !initialState || authorization.version() != 0) {
            throw new IllegalArgumentException("Authorization and consumed verification conflict");
        }
        boolean pendingResult = acceptedAt.isBefore(authorization.decision().effectiveAt());
        if (pendingResult != (authorization.state() == AuthorizationState.PENDING)) {
            throw new IllegalArgumentException("Acceptance time conflicts with authorization state");
        }
    }
}
