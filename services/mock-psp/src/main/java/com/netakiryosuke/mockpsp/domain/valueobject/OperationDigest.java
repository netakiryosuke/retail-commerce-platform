package com.netakiryosuke.mockpsp.domain.valueobject;

import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record OperationDigest(
    @NotNull
    @Pattern(regexp = "[0-9a-f]{64}")
    String value
) {
    public OperationDigest(String value) {
        this.value = value;
        DomainValidator.validate(this);
    }

    @Override
    public String toString() {
        return "OperationDigest[redacted]";
    }
}
