package com.netakiryosuke.mockpsp.domain.valueobject;

import com.netakiryosuke.mockpsp.domain.validation.CodePointLength;
import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;

public record MockVerificationToken(
    @NotNull
    @CodePointLength(max = 128)
    String value
) {
    public MockVerificationToken(String value) {
        this.value = value;
        DomainValidator.validate(this);
    }

    @Override
    public String toString() {
        return "MockVerificationToken[redacted]";
    }
}
