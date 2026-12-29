package com.netakiryosuke.member.domain.entity;

import java.util.Objects;
import java.util.UUID;

/** 発行者と主体の組を識別子とする認証紐付け集約。 */
public record MemberIdentityLink(String issuer, String subject, UUID memberId) {
    public MemberIdentityLink {
        Objects.requireNonNull(issuer);
        Objects.requireNonNull(subject);
        Objects.requireNonNull(memberId);
        if (issuer.isBlank() || subject.isBlank()) {
            throw new IllegalArgumentException("認証主体が必要です");
        }
    }

    @Override
    public String toString() {
        return "MemberIdentityLink[redacted]";
    }
}
