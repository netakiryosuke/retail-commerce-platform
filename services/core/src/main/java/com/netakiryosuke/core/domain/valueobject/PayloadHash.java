package com.netakiryosuke.core.domain.valueobject;

import com.netakiryosuke.core.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Arrays;

public record PayloadHash(
        @NotNull
        @Size(min = 32, max = 32)
        byte[] value) {

    public PayloadHash(byte[] value) {
        this.value = value == null ? null : value.clone();
        DomainValidator.validate(this);
    }

    @Override
    public byte[] value() {
        return value.clone();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PayloadHash hash && Arrays.equals(value, hash.value);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(value);
    }

    @Override
    public String toString() {
        return "PayloadHash[redacted]";
    }
}
