package com.netakiryosuke.inventory.domain.valueobject;

import com.netakiryosuke.inventory.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;

public record IdempotencyKey(@NotNull String value) {
    public IdempotencyKey(String value) {
        this.value = value;
        DomainValidator.validate(this);
        int length = value.codePointCount(0, value.length());
        if (length < 16 || length > 128 || value.codePoints().anyMatch(character ->
                character == 0 || (character >= 0xD800 && character <= 0xDFFF))) {
            throw new IllegalArgumentException("Invalid idempotency key");
        }
    }

    @Override
    public String toString() {
        return "IdempotencyKey[redacted]";
    }
}
