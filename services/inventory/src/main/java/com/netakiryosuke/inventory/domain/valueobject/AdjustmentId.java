package com.netakiryosuke.inventory.domain.valueobject;

import com.netakiryosuke.inventory.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record AdjustmentId(
        @NotNull
        UUID value
) {
    public AdjustmentId(UUID value) {
        this.value = value;
        DomainValidator.validate(this);
    }
}
