package com.netakiryosuke.member.application.service;

import com.netakiryosuke.member.application.port.IdentityLinks;
import com.netakiryosuke.member.application.port.contract.VerifiedIdentity;
import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.exception.MemberCodeConflict;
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
    private final MemberRepository members;
    private final IdentityLinks identities;

    public RegistrationService(MemberRepository members, IdentityLinks identities) {
        this.members = members;
        this.identities = identities;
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
        UUID id = UUID.randomUUID();
        for (int attempt = 1; ; attempt++) {
            Member member = factory.apply(id, UUID.randomUUID());
            try {
                members.save(member);
            } catch (MemberCodeConflict conflict) {
                if (attempt == 3) {
                    throw conflict;
                }
                continue;
            }
            identities.link(identity, id);
            return member;
        }
    }

    @Transactional
    public Member.Full promote(VerifiedIdentity identity, long version, Profile profile) {
        Member current = members.findById(identities.resolve(identity)).orElseThrow();
        Member.Full promoted = current.promote(version, profile);
        members.save(promoted);
        return promoted;
    }
}
