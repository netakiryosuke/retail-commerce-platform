package com.netakiryosuke.member.domain.valueobject;

import com.netakiryosuke.member.domain.validation.CodePointLength;
import com.netakiryosuke.member.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

public record Consent(
    @NotBlank
    @CodePointLength(max = 64)
    String termsVersion,
    @NotNull
    Instant acceptedAt,
    boolean newsletter,
    boolean directMail
) {
    public Consent(String termsVersion, Instant acceptedAt, boolean newsletter, boolean directMail) {
        this.termsVersion = termsVersion;
        this.acceptedAt = acceptedAt;
        this.newsletter = newsletter;
        this.directMail = directMail;
        DomainValidator.validate(this);
    }

    public Consent(String termsVersion, Instant acceptedAt) {
        this(termsVersion, acceptedAt, false, false);
    }

    public Consent acceptAt(Instant acceptedAt) {
        return new Consent(termsVersion, acceptedAt, newsletter, directMail);
    }
}
