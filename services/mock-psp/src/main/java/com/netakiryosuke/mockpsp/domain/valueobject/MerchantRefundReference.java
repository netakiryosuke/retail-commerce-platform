package com.netakiryosuke.mockpsp.domain.valueobject;

import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record MerchantRefundReference(
    @NotNull
    UUID value
) {
    public MerchantRefundReference(UUID value) {
        this.value = value;
        DomainValidator.validate(this);
    }
}
