package com.netakiryosuke.member.domain.entity;

import com.netakiryosuke.member.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record MemberEligibility(
    @NotNull
    UUID memberId,
    boolean purchaseAllowed,
    boolean pointEarnAllowed,
    boolean pointRedeemAllowed,
    @PositiveOrZero
    long memberVersion
) {
    public MemberEligibility(UUID memberId, boolean purchaseAllowed, boolean pointEarnAllowed,
            boolean pointRedeemAllowed, long memberVersion) {
        this.memberId = memberId;
        this.purchaseAllowed = purchaseAllowed;
        this.pointEarnAllowed = pointEarnAllowed;
        this.pointRedeemAllowed = pointRedeemAllowed;
        this.memberVersion = memberVersion;
        DomainValidator.validate(this);
        if (purchaseAllowed != pointEarnAllowed || (pointRedeemAllowed && !purchaseAllowed)) {
            throw new IllegalArgumentException("会員資格の組合せが不正です");
        }
    }

    public static MemberEligibility evaluate(Member member, boolean withdrawalPending, boolean identityCurrent) {
        if (withdrawalPending || !identityCurrent) {
            return denied(member.id(), member.version());
        }
        return switch (member) {
            case Member.Provisional provisional ->
                    new MemberEligibility(provisional.id(), true, true, false, provisional.version());
            case Member.Full full -> new MemberEligibility(full.id(), true, true, true, full.version());
            case Member.Withdrawn withdrawn -> denied(withdrawn.id(), withdrawn.version());
        };
    }

    public static MemberEligibility denied(UUID memberId, long memberVersion) {
        return new MemberEligibility(memberId, false, false, false, memberVersion);
    }
}
