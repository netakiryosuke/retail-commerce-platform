package com.netakiryosuke.inventory.domain.valueobject;

import com.netakiryosuke.inventory.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record ShipmentId(
        @NotNull
        UUID value
) {
    public ShipmentId(UUID value) {
        this.value = value;
        DomainValidator.validate(this);
    }
}
