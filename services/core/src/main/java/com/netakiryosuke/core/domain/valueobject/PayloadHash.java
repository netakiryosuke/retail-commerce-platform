package com.netakiryosuke.core.domain.valueobject;

import com.netakiryosuke.core.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

public record PayloadHash(
        @NotNull
        @Size(min = 32, max = 32)
        byte[] value) {

    public PayloadHash(byte[] value) {
        this.value = value == null ? null : value.clone();
        DomainValidator.validate(this);
    }

    /**
     * Computes evidence from the unchanged, already validated Kafka value bytes.
     * The caller must first validate strict UTF-8, the schema (including duplicate keys),
     * canonical IDs and the Kafka key. This factory does not parse or validate JSON.
     */
    public static PayloadHash fromValidatedWireBytes(byte[] wireBytes) {
        if (wireBytes == null || wireBytes.length == 0) {
            throw new IllegalArgumentException("Wire value is required");
        }
        try {
            return new PayloadHash(MessageDigest.getInstance("SHA-256").digest(wireBytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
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
