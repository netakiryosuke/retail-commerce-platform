package com.netakiryosuke.member.application.service;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import com.netakiryosuke.member.domain.exception.MemberCodeConflictException;
import com.netakiryosuke.member.domain.repository.MemberIdentityLinkRepository;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
import com.netakiryosuke.member.security.AuthenticatedIdentity;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RegistrationService {
    private final MemberRepository memberRepository;
    private final MemberIdentityLinkRepository memberIdentityLinkRepository;

    public RegistrationService(MemberRepository memberRepository, MemberIdentityLinkRepository memberIdentityLinkRepository) {
        this.memberRepository = memberRepository;
        this.memberIdentityLinkRepository = memberIdentityLinkRepository;
    }

    @Transactional
    public Member registerProvisional(AuthenticatedIdentity identity, Consent consent) {
        return register(identity, (id, code) -> new Member.Provisional(id, code, 0, consent));
    }

    @Transactional
    public Member registerFull(AuthenticatedIdentity identity, Consent consent, Profile profile) {
        return register(identity, (id, code) -> new Member.Full(id, code, 0, consent, profile));
    }

    private Member register(AuthenticatedIdentity identity,
                            BiFunction<UUID, UUID, Member> factory) {
        Objects.requireNonNull(identity);
        UUID memberId = UUID.randomUUID();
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
