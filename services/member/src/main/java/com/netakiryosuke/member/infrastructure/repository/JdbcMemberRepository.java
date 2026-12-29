package com.netakiryosuke.member.infrastructure.repository;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
class JdbcMemberRepository implements MemberRepository {
    private final MemberDao memberDao;

    JdbcMemberRepository(MemberDao memberDao) {
        this.memberDao = memberDao;
    }

    @Override
    public Optional<Member> findById(UUID id) {
        return memberDao.findById(id);
    }

    @Override
    public Member save(Member member) {
        if (member.version() == 0) {
            memberDao.insert(member);
            memberDao.insertConsent(member.id(), member.registrationConsent());
        } else if (member instanceof Member.Full promoted) {
            memberDao.savePromotion(promoted);
        } else {
            throw new IllegalStateException("仮会員の更新は対象外です");
        }
        return findById(member.id()).orElseThrow();
    }
}
