package com.netakiryosuke.member.application.service;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import com.netakiryosuke.member.domain.repository.MemberIdentityLinkRepository;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.IdempotencyKey;
import com.netakiryosuke.member.domain.valueobject.Profile;
import com.netakiryosuke.member.security.AuthenticatedIdentity;
import com.netakiryosuke.member.security.AuthenticatedIdentityProvider;
import com.netakiryosuke.member.security.IdentityUnavailableException;
import java.util.Objects;
import org.springframework.security.access.prepost.PreAuthorize;

public class MemberRegistrationApplicationService {
    private final AuthenticatedIdentityProvider identityProvider;
    private final MemberRegistrationOperations operations;
    private final RegistrationService registrationService;
    private final MemberIdentityLinkRepository identityRepository;
    private final MemberRepository memberRepository;

    public MemberRegistrationApplicationService(AuthenticatedIdentityProvider identityProvider,
            MemberRegistrationOperations operations, RegistrationService registrationService,
            MemberIdentityLinkRepository identityRepository, MemberRepository memberRepository) {
        this.identityProvider = identityProvider;
        this.operations = operations;
        this.registrationService = registrationService;
        this.identityRepository = identityRepository;
        this.memberRepository = memberRepository;
    }

    @PreAuthorize("hasAuthority('SCOPE_member.register')")
    public Member.Provisional register(Consent consent, IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(consent);
        Objects.requireNonNull(idempotencyKey);
        AuthenticatedIdentity identity = identityProvider.current().identity();
        return operations.register(identity, idempotencyKey, consent, () -> {
            rejectExistingMember(identity);
            return (Member.Provisional) registrationService.registerProvisional(identity, consent);
        });
    }

    @PreAuthorize("hasAuthority('SCOPE_member.register')")
    public Member.Full register(Consent consent, Profile profile, IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(consent);
        Objects.requireNonNull(profile);
        Objects.requireNonNull(idempotencyKey);
        AuthenticatedIdentity identity = identityProvider.current().identity();
        return operations.register(identity, idempotencyKey, consent, profile, () -> {
            rejectExistingMember(identity);
            return (Member.Full) registrationService.registerFull(identity, consent, profile);
        });
    }

    @PreAuthorize("hasAuthority('SCOPE_member.promote')")
    public Member.Full promote(Member.Full member, long expectedVersion, IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(member);
        Objects.requireNonNull(idempotencyKey);
        AuthenticatedIdentity identity = identityProvider.current().identity();
        return operations.promote(identity, idempotencyKey, member, expectedVersion,
                () -> promoteOwnedMember(identity, member, expectedVersion));
    }

    private void rejectExistingMember(AuthenticatedIdentity identity) {
        if (identityRepository.findByIssuerAndSubject(identity.issuer(), identity.subject()).isPresent()) {
            throw new MemberRegistrationConflictException();
        }
    }

    private Member.Full promoteOwnedMember(AuthenticatedIdentity identity, Member.Full candidate, long expectedVersion) {
        MemberIdentityLink link = identityRepository.findByIssuerAndSubject(identity.issuer(), identity.subject())
                .filter(owned -> Objects.equals(owned.memberId(), candidate.id()))
                .orElseThrow(MemberNotFoundException::new);
        Member current = memberRepository.findById(link.memberId()).orElseThrow(IdentityUnavailableException::new);
        if (current.version() != expectedVersion) {
            throw new MemberVersionConflictException();
        }
        if (!(current instanceof Member.Provisional)) {
            throw new MemberRegistrationConflictException();
        }
        if (!Objects.equals(current.code(), candidate.code())
                || !Objects.equals(current.registrationConsent(), candidate.registrationConsent())) {
            throw new IllegalArgumentException("会員識別子または登録同意を変更できません");
        }
        Member.Full promoted = current.promote(expectedVersion, candidate.profile());
        return (Member.Full) memberRepository.save(promoted);
    }
}
