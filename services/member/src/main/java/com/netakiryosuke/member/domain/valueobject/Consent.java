package com.netakiryosuke.member.domain.valueobject;

import java.time.Instant;
import java.util.Objects;

public record Consent(String termsVersion, Instant acceptedAt, boolean newsletter, boolean directMail) {
    public Consent {
        if (termsVersion.isBlank()) {
            throw new IllegalArgumentException("同意した規約の版が必要です");
        }
        Objects.requireNonNull(acceptedAt);
    }

    public Consent(String termsVersion, Instant acceptedAt) {
        this(termsVersion, acceptedAt, false, false);
    }
}
