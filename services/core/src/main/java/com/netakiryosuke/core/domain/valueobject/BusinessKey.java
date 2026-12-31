package com.netakiryosuke.core.domain.valueobject;

import com.netakiryosuke.core.domain.validation.CodePointLength;
import com.netakiryosuke.core.domain.validation.DomainValidator;
import com.netakiryosuke.core.infrastructure.DomainDependencyProbe;
import jakarta.validation.constraints.NotNull;

public record BusinessKey(
        @NotNull
        @CodePointLength(max = 200)
        String value) {

    public BusinessKey(String value) {
        this.value = DomainDependencyProbe.identity(value);
        DomainValidator.validate(this);
    }

    @Override
    public String toString() {
        return "BusinessKey[redacted]";
    }
}
