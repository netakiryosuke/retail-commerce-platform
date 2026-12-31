package com.netakiryosuke.member.application.service;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.repository.MemberIdentityLinkRepository;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.valueobject.VerifiedEmail;
import com.netakiryosuke.member.security.AuthenticatedIdentity;
import com.netakiryosuke.member.security.AuthenticatedIdentityProvider;
import com.netakiryosuke.member.security.IdentityUnavailableException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(prefix = "member.security.customer", name = "issuer")
public class MemberApplicationService {
    private final AuthenticatedIdentityProvider authenticatedIdentityProvider;
    private final MemberIdentityLinkRepository memberIdentityLinkRepository;
    private final MemberRepository memberRepository;

    public MemberApplicationService(AuthenticatedIdentityProvider authenticatedIdentityProvider,
            MemberIdentityLinkRepository memberIdentityLinkRepository, MemberRepository memberRepository) {
        this.authenticatedIdentityProvider = authenticatedIdentityProvider;
        this.memberIdentityLinkRepository = memberIdentityLinkRepository;
        this.memberRepository = memberRepository;
    }

    @PreAuthorize("hasAuthority('SCOPE_member.read')")
    public Member lookup(UUID memberId) {
        AuthenticatedIdentity identity = authenticatedIdentityProvider.current().identity();
        return lookupOwnedMember(identity, memberId);
    }

    @PreAuthorize("hasAuthority('SCOPE_member.read')")
    public Optional<VerifiedEmail> lookupVerifiedEmail(UUID memberId) {
        AuthenticatedIdentityProvider.VerifiedCustomer customer = authenticatedIdentityProvider.current();
        lookupOwnedMember(customer.identity(), memberId);
        try {
            return Optional.of(new VerifiedEmail(customer.verifiedEmail()));
        } catch (IllegalArgumentException exception) {
            throw new IdentityUnavailableException();
        }
    }

    private Member lookupOwnedMember(AuthenticatedIdentity identity, UUID memberId) {
        UUID ownMemberId = memberIdentityLinkRepository.findByIssuerAndSubject(identity.issuer(), identity.subject())
                .filter(link -> link.memberId().equals(memberId))
                .orElseThrow(MemberNotFoundException::new)
                .memberId();
        return memberRepository.findById(ownMemberId).orElseThrow(IdentityUnavailableException::new);
    }
}
