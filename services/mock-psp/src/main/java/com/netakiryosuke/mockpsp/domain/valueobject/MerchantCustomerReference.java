package com.netakiryosuke.mockpsp.domain.valueobject;

import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record MerchantCustomerReference(
    @NotNull
    UUID value
) {
    public MerchantCustomerReference(UUID value) {
        this.value = value;
        DomainValidator.validate(this);
    }
}
