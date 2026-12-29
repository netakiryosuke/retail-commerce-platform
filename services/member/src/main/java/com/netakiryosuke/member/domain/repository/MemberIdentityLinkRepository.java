package com.netakiryosuke.member.domain.repository;

import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import java.util.Optional;

public interface MemberIdentityLinkRepository {
    Optional<MemberIdentityLink> findByIssuerAndSubject(String issuer, String subject);

    MemberIdentityLink save(MemberIdentityLink link);
}
