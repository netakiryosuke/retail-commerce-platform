package com.netakiryosuke.mockpsp.domain.valueobject;

import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record AuthorizationId(
    @NotNull
    UUID value
) {
    public AuthorizationId(UUID value) {
        this.value = value;
        DomainValidator.validate(this);
    }
}
