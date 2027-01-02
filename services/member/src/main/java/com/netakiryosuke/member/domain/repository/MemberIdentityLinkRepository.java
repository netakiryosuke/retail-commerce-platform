package com.netakiryosuke.member.domain.repository;

import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import java.util.Optional;
import java.util.UUID;

public interface MemberIdentityLinkRepository {
    Optional<MemberIdentityLink> findByIssuerAndSubject(String issuer, String subject);

    Optional<MemberIdentityLink> findByMemberId(UUID memberId);

    MemberIdentityLink save(MemberIdentityLink link);
}
