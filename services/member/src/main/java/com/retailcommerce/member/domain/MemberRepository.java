package com.retailcommerce.member.domain;

import java.util.UUID;

public interface MemberRepository {
    Member get(UUID id);

    // false は会員コードの衝突に限定する。
    boolean insert(Member member, Consent consent);

    void savePromotion(Member.Full promoted);
}
