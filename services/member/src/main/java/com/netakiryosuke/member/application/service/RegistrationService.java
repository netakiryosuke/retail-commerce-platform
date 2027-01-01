package com.netakiryosuke.member.application.service;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import com.netakiryosuke.member.domain.exception.MemberCodeConflictException;
import com.netakiryosuke.member.domain.repository.MemberIdentityLinkRepository;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
import com.netakiryosuke.member.security.AuthenticatedIdentity;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RegistrationService {
    private final Clock clock;
    private final MemberRepository memberRepository;
    private final MemberIdentityLinkRepository memberIdentityLinkRepository;

    public RegistrationService(MemberRepository memberRepository,
                               MemberIdentityLinkRepository memberIdentityLinkRepository, Clock clock) {
        this.clock = clock;
        this.memberRepository = memberRepository;
        this.memberIdentityLinkRepository = memberIdentityLinkRepository;
    }

    @Transactional
    public Member registerProvisional(AuthenticatedIdentity identity, Consent consent) {
        Consent accepted = accept(consent);
        return register(identity, accepted.acceptedAt(), (id, code) -> new Member.Provisional(id, code, 0, accepted));
    }

    @Transactional
    public Member registerFull(AuthenticatedIdentity identity, Consent consent, Profile profile) {
        Consent accepted = accept(consent);
        return register(identity, accepted.acceptedAt(), (id, code) -> new Member.Full(id, code, 0, accepted, profile));
    }

    private Consent accept(Consent consent) {
        Instant acceptedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return new Consent(consent.termsVersion(), acceptedAt, consent.newsletter(), consent.directMail());
    }

    private static UUID newMemberId(Instant registeredAt) {
        // RFC 9562 §5.7。v4の乱数から上位側の12ビットとvariantを含む下位側を再利用する。
        UUID random = UUID.randomUUID();
        long mostSignificantBits = (registeredAt.toEpochMilli() << 16) | 0x7000L | (random.getMostSignificantBits() & 0xfffL);
        return new UUID(mostSignificantBits, random.getLeastSignificantBits());
    }

    private Member register(AuthenticatedIdentity identity, Instant registeredAt,
                            BiFunction<UUID, UUID, Member> factory) {
        Objects.requireNonNull(identity);
        UUID memberId = newMemberId(registeredAt);
        for (int attempt = 1; ; attempt++) {
            Member savedMember;
            try {
                savedMember = memberRepository.save(factory.apply(memberId, UUID.randomUUID()));
            } catch (MemberCodeConflictException conflict) {
                if (attempt == 3) {
                    throw conflict;
                }
                continue;
            }
            memberIdentityLinkRepository.save(new MemberIdentityLink(identity.issuer(), identity.subject(), savedMember.id()));
            return savedMember;
        }
    }

    @Transactional
    public Member.Full promote(AuthenticatedIdentity identity, long version, Profile profile) {
        MemberIdentityLink link = memberIdentityLinkRepository.findByIssuerAndSubject(identity.issuer(), identity.subject())
                .orElseThrow();
        Member current = memberRepository.findById(link.memberId()).orElseThrow();
        Member.Full promoted = current.promote(version, profile);
        return (Member.Full) memberRepository.save(promoted);
    }
}
