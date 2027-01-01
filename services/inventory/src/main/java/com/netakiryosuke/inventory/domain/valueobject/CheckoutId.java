package com.netakiryosuke.inventory.domain.valueobject;

import com.netakiryosuke.inventory.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record CheckoutId(
        @NotNull
        UUID value
) {
    public CheckoutId(UUID value) {
        this.value = value;
        DomainValidator.validate(this);
    }
}
