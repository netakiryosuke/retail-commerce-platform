package com.netakiryosuke.member.infrastructure.repository;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.valueobject.Profile;
import com.netakiryosuke.member.infrastructure.dao.ConsentDao;
import com.netakiryosuke.member.infrastructure.dao.MemberDao;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
class JdbcMemberRepository implements MemberRepository {
    private final MemberDao memberDao;
    private final ConsentDao consentDao;

    JdbcMemberRepository(MemberDao memberDao, ConsentDao consentDao) {
        this.memberDao = memberDao;
        this.consentDao = consentDao;
    }

    @Override
    public Optional<Member> findById(UUID id) {
        return restore(memberDao.selectById(id), id);
    }

    @Override
    public Optional<Member> findByIdForUpdate(UUID id) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("会員のロックには書込みトランザクションが必要です");
        }
        return restore(memberDao.selectByIdForUpdate(id), id);
    }

    private Optional<Member> restore(Optional<MemberDao.MemberRow> selected, UUID id) {
        return selected.flatMap(row -> consentDao.selectByMemberId(id)
                .<Member>map(consent -> switch (row.status()) {
                    case "PROVISIONAL" -> new Member.Provisional(row.id(), row.code(), row.version(), consent);
                    case "FULL" -> new Member.Full(row.id(), row.code(), row.version(), consent,
                            new Profile(row.name(), row.kana(), row.birthDate(), row.phone(), row.address(), row.gender()));
                    default -> throw new IllegalStateException("不明な会員状態です");
                }));
    }

    @Override
    public Member save(Member member) {
        if (member.version() == 0) {
            memberDao.insert(member);
            consentDao.insert(member.id(), member.registrationConsent());
        } else if (member instanceof Member.Full promoted) {
            memberDao.updatePromotion(promoted);
        } else {
            throw new IllegalStateException("仮会員の更新は対象外です");
        }
        return findById(member.id()).orElseThrow();
    }
}
