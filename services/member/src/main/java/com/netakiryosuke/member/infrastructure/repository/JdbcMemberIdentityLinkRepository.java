package com.netakiryosuke.member.infrastructure.repository;

import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import com.netakiryosuke.member.domain.repository.MemberIdentityLinkRepository;
import com.netakiryosuke.member.infrastructure.dao.MemberIdentityLinkDao;
import java.util.Optional;
import org.springframework.stereotype.Repository;

@Repository
class JdbcMemberIdentityLinkRepository implements MemberIdentityLinkRepository {
    private final MemberIdentityLinkDao dao;

    JdbcMemberIdentityLinkRepository(MemberIdentityLinkDao dao) {
        this.dao = dao;
    }

    @Override
    public Optional<MemberIdentityLink> findByIssuerAndSubject(String issuer, String subject) {
        return dao.selectMemberIdByIssuerAndSubject(issuer, subject)
                .map(memberId -> new MemberIdentityLink(issuer, subject, memberId));
    }

    @Override
    public MemberIdentityLink save(MemberIdentityLink link) {
        dao.insert(link);
        return link;
    }
}
