package com.netakiryosuke.member.domain.valueobject;

import com.netakiryosuke.member.domain.validation.DomainValidator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record VerifiedEmail(
    @NotBlank
    @Email
    String value
) {
    public VerifiedEmail(String value) {
        this.value = value;
        DomainValidator.validate(this);
    }

    @Override
    public String toString() {
        return "VerifiedEmail[redacted]";
    }
}
