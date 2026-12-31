package com.netakiryosuke.productmaster.domain.valueobject;

import com.netakiryosuke.productmaster.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record SkuCostId(
        @NotNull
        UUID value
) {
    public SkuCostId(UUID value) {
        this.value = value;
        DomainValidator.validate(this);
    }
}
