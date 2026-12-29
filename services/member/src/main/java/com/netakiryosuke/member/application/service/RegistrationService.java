package com.netakiryosuke.member.application.service;

import com.netakiryosuke.member.application.port.IdentityLinkRepository;
import com.netakiryosuke.member.application.port.contract.VerifiedIdentity;
import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.exception.MemberCodeConflictException;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RegistrationService {
    private final MemberRepository memberRepository;
    private final IdentityLinkRepository identityLinkRepository;

    public RegistrationService(MemberRepository memberRepository, IdentityLinkRepository identityLinkRepository) {
        this.memberRepository = memberRepository;
        this.identityLinkRepository = identityLinkRepository;
    }

    @Transactional
    public Member registerProvisional(VerifiedIdentity identity, Consent consent) {
        return register(identity, (id, code) -> new Member.Provisional(id, code, 0, consent));
    }

    @Transactional
    public Member registerFull(VerifiedIdentity identity, Consent consent, Profile profile) {
        return register(identity, (id, code) -> new Member.Full(id, code, 0, consent, profile));
    }

    private Member register(VerifiedIdentity identity,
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
            identityLinkRepository.link(identity, savedMember.id());
            return savedMember;
        }
    }

    @Transactional
    public Member.Full promote(VerifiedIdentity identity, long version, Profile profile) {
        Member current = memberRepository.findById(identityLinkRepository.resolve(identity)).orElseThrow();
        Member.Full promoted = current.promote(version, profile);
        return (Member.Full) memberRepository.save(promoted);
    }
}
