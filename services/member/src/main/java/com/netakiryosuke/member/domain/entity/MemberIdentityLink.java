package com.netakiryosuke.member.domain.entity;

import com.netakiryosuke.member.domain.validation.CodePointLength;
import com.netakiryosuke.member.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** 発行者と主体の組を識別子とする認証紐付け集約。 */
public record MemberIdentityLink(@NotBlank @CodePointLength(max = 255) String issuer,
                                 @NotBlank @CodePointLength(max = 255) String subject,
                                 @NotNull UUID memberId) {
    public MemberIdentityLink(String issuer, String subject, UUID memberId) {
        this.issuer = issuer;
        this.subject = subject;
        this.memberId = memberId;
        DomainValidator.validate(this);
    }

    @Override
    public String toString() {
        return "MemberIdentityLink[redacted]";
    }
}
