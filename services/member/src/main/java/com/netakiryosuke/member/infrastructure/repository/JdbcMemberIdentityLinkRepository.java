package com.netakiryosuke.member.infrastructure.repository;

import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import com.netakiryosuke.member.domain.repository.MemberIdentityLinkRepository;
import com.netakiryosuke.member.infrastructure.dao.MemberIdentityLinkDao;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
class JdbcMemberIdentityLinkRepository implements MemberIdentityLinkRepository {
    private final MemberIdentityLinkDao memberIdentityLinkDao;

    JdbcMemberIdentityLinkRepository(MemberIdentityLinkDao memberIdentityLinkDao) {
        this.memberIdentityLinkDao = memberIdentityLinkDao;
    }

    @Override
    public Optional<MemberIdentityLink> findByIssuerAndSubject(String issuer, String subject) {
        return memberIdentityLinkDao.selectMemberIdByIssuerAndSubject(issuer, subject)
                .map(memberId -> new MemberIdentityLink(issuer, subject, memberId));
    }

    @Override
    public Optional<MemberIdentityLink> findByMemberId(UUID memberId) {
        return memberIdentityLinkDao.selectByMemberId(memberId);
    }

    @Override
    public MemberIdentityLink save(MemberIdentityLink link) {
        memberIdentityLinkDao.insert(link);
        return link;
    }
}
