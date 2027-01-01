package com.netakiryosuke.ec.domain.valueobject;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record EcCategoryLink(
        @NotNull
        UUID ecProductId,
        @NotNull
        UUID ecCategoryId
) {
    public EcCategoryLink(UUID ecProductId, UUID ecCategoryId) {
        this.ecProductId = ecProductId;
        this.ecCategoryId = ecCategoryId;
        DomainValidator.validate(this);
    }
}
