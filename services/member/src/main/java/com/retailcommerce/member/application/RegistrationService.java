package com.retailcommerce.member.application;

import com.retailcommerce.member.domain.Consent;
import com.retailcommerce.member.domain.Member;
import com.retailcommerce.member.domain.MemberRepository;
import com.retailcommerce.member.domain.Profile;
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
        return register(identity, consent, (id, code) -> new Member.Provisional(id, code, 0));
    }

    @Transactional
    public Member registerFull(VerifiedIdentity identity, Consent consent, Profile profile) {
        return register(identity, consent, (id, code) -> new Member.Full(id, code, 0, profile));
    }

    private Member register(VerifiedIdentity identity, Consent consent,
                            BiFunction<UUID, UUID, Member> factory) {
        Objects.requireNonNull(identity);
        Objects.requireNonNull(consent);
        UUID id = UUID.randomUUID();
        for (int attempt = 0; attempt < 3; attempt++) {
            Member member = factory.apply(id, UUID.randomUUID());
            if (members.insert(member, consent)) {
                identities.link(identity, id);
                return member;
            }
        }
        throw new IllegalStateException("会員コードを発行できません");
    }

    @Transactional
    public Member.Full promote(VerifiedIdentity identity, long version, Profile profile) {
        Member current = members.get(identities.resolve(identity));
        Member.Full promoted = current.promote(version, profile);
        members.savePromotion(promoted);
        return promoted;
    }
}
