package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

public record AuthorizationAcceptance(
    @NotNull
    @Valid
    Authorization authorization,
    @NotNull
    @Valid
    MockVerification consumedVerification
) {
    public AuthorizationAcceptance(Authorization authorization, MockVerification consumedVerification) {
        this.authorization = authorization;
        this.consumedVerification = consumedVerification;
        DomainValidator.validate(this);
        if (!authorization.methodId().equals(consumedVerification.methodId())
                || consumedVerification.usedAt() == null) {
            throw new IllegalArgumentException("Authorization and consumed verification conflict");
        }
    }
}
