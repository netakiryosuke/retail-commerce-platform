package com.netakiryosuke.mockpsp.domain.valueobject;

import com.netakiryosuke.mockpsp.domain.validation.CodePointLength;
import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotBlank;

public record MerchantId(
    @NotBlank
    @CodePointLength(max = 128)
    String value
) {
    public MerchantId(String value) {
        this.value = value;
        DomainValidator.validate(this);
    }
}
