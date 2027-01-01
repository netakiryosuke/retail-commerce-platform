package com.netakiryosuke.ec.domain.valueobject;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record EcImageLink(
        @NotNull
        UUID imageId,
        @PositiveOrZero
        int position
) {
    public EcImageLink(UUID imageId, int position) {
        this.imageId = imageId;
        this.position = position;
        DomainValidator.validate(this);
    }
}
