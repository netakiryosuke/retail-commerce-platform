package com.netakiryosuke.member.domain.valueobject;

import com.netakiryosuke.member.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record IdempotencyRecordKey(
    @NotNull
    @Pattern(regexp = "[0-9a-f]{64}")
    String actorScopeHash,
    @NotNull
    Operation operation,
    @NotNull
    @Pattern(regexp = "[0-9a-f]{64}")
    String keyHash
) {
    public enum Operation {
        REGISTER, PROMOTE, UPDATE
    }

    public IdempotencyRecordKey(String actorScopeHash, Operation operation, String keyHash) {
        this.actorScopeHash = actorScopeHash;
        this.operation = operation;
        this.keyHash = keyHash;
        DomainValidator.validate(this);
    }

    @Override
    public String toString() {
        return "IdempotencyRecordKey[redacted]";
    }
}
