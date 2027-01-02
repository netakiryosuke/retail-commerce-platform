package com.netakiryosuke.member.infrastructure.repository;

import com.github.f4b6a3.uuid.UuidCreator;
import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.exception.MemberCodeConflictException;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
import com.netakiryosuke.member.infrastructure.dao.ConsentDao;
import com.netakiryosuke.member.infrastructure.dao.MemberDao;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
class JdbcMemberRepository implements MemberRepository {
    private final MemberDao memberDao;
    private final ConsentDao consentDao;
    private final Clock clock;

    JdbcMemberRepository(MemberDao memberDao, ConsentDao consentDao, Clock clock) {
        this.memberDao = memberDao;
        this.consentDao = consentDao;
        this.clock = clock;
    }

    @Override
    public Optional<Member> findById(UUID id) {
        return memberDao.selectById(id).flatMap(this::restore);
    }

    @Override
    public Optional<Member> findByIdForUpdate(UUID id) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("会員のロックには書込みトランザクションが必要です");
        }
        return memberDao.selectByIdForUpdate(id).flatMap(this::restore);
    }

    private Optional<Member> restore(MemberDao.MemberRow row) {
        return consentDao.selectByMemberId(row.id())
                .<Member>map(consent -> switch (row.status()) {
                    case "PROVISIONAL" -> new Member.Provisional(row.id(), row.code(), row.version(), consent);
                    case "FULL" -> new Member.Full(row.id(), row.code(), row.version(), consent,
                            new Profile(row.name(), row.kana(), row.birthDate(), row.phone(), row.address(), row.gender()));
                    case "WITHDRAWN" -> throw new IllegalStateException("退会復元は未配備です");
                    default -> throw new IllegalStateException("不明な会員状態です");
                });
    }

    @Override
    @Transactional(noRollbackFor = MemberCodeConflictException.class)
    public Member save(Member member) {
        if (member instanceof Member.Withdrawn) {
            throw new IllegalStateException("退会保存は未配備です");
        }
        if (member.version() == 0) {
            memberDao.insert(member);
            consentDao.insert(member.id(), member.registrationConsent());
        } else {
            saveRevision(member);
        }
        return findById(member.id()).orElseThrow();
    }

    private void saveRevision(Member member) {
        Member current = findByIdForUpdate(member.id()).orElseThrow(
                () -> new IllegalStateException("会員情報を再取得してください"));
        if (current.version() != member.version() - 1 || !current.code().equals(member.code())) {
            throw new IllegalStateException("会員情報を再取得してください");
        }
        if (current instanceof Member.Provisional && member instanceof Member.Full full) {
            memberDao.updatePromotion(current.promote(current.version(), full.profile()));
            return;
        }
        Member candidate = switch (member) {
            case Member.Provisional provisional -> new Member.Provisional(provisional.id(), provisional.code(),
                    current.version(), provisional.registrationConsent());
            case Member.Full full -> new Member.Full(full.id(), full.code(), current.version(),
                    full.registrationConsent(), full.profile());
            case Member.Withdrawn withdrawn -> throw new IllegalStateException("退会保存は未配備です");
        };
        Member revised = current.revise(candidate, current.version());
        memberDao.update(revised);
        updateMarketingConsent(current, revised);
    }

    private void updateMarketingConsent(Member current, Member revised) {
        Consent before = current.registrationConsent();
        Consent after = revised.registrationConsent();
        if (before.equals(after)) {
            return;
        }
        Instant changedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        consentDao.updateMarketing(revised.id(), after);
        if (before.newsletter() != after.newsletter()) {
            consentDao.insertMarketingHistory(UuidCreator.getTimeOrderedEpoch(changedAt), revised.id(),
                    "NEWSLETTER", after.newsletter(), changedAt, revised.version());
        }
        if (before.directMail() != after.directMail()) {
            consentDao.insertMarketingHistory(UuidCreator.getTimeOrderedEpoch(changedAt), revised.id(),
                    "DIRECT_MAIL", after.directMail(), changedAt, revised.version());
        }
    }

}
