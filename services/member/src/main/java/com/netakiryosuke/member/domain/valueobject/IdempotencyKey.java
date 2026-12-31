package com.netakiryosuke.member.domain.valueobject;

import com.netakiryosuke.member.domain.validation.CodePointLength;
import com.netakiryosuke.member.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotBlank;

public record IdempotencyKey(
    @NotBlank
    @CodePointLength(max = 128)
    String value
) {
    public IdempotencyKey(String value) {
        this.value = value;
        DomainValidator.validate(this);
        if (value.codePointCount(0, value.length()) < 16) {
            throw new IllegalArgumentException("冪等キーの長さが不正です");
        }
    }

    @Override
    public String toString() {
        return "IdempotencyKey[redacted]";
    }
}
