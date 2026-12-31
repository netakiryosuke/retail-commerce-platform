package com.netakiryosuke.mockpsp.domain.valueobject;

import com.netakiryosuke.mockpsp.domain.validation.CodePointLength;
import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;

public record IdempotencyKey(
    @NotNull
    @CodePointLength(max = 128)
    String value
) {
    public IdempotencyKey(String value) {
        this.value = value;
        DomainValidator.validate(this);
        if (value.codePointCount(0, value.length()) < 16) {
            throw new IllegalArgumentException("Idempotency key is too short");
        }
    }

    @Override
    public String toString() {
        return "IdempotencyKey[redacted]";
    }
}
