package com.netakiryosuke.member.application.service;

import com.netakiryosuke.member.application.port.MemberIdentityCurrentness;
import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.entity.MemberEligibility;
import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import com.netakiryosuke.member.domain.repository.MemberIdentityLinkRepository;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.repository.MemberWithdrawalStateRepository;
import com.netakiryosuke.member.domain.valueobject.VerifiedEmail;
import com.netakiryosuke.member.domain.valueobject.WithdrawalRequestStatus;
import com.netakiryosuke.member.security.AuthenticatedIdentity;
import com.netakiryosuke.member.security.AuthenticatedIdentityProvider;
import com.netakiryosuke.member.security.IdentityUnavailableException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(prefix = "member.security.customer", name = "issuer")
public class MemberApplicationService {
    private final AuthenticatedIdentityProvider authenticatedIdentityProvider;
    private final MemberIdentityLinkRepository memberIdentityLinkRepository;
    private final MemberRepository memberRepository;
    private final ObjectProvider<MemberWithdrawalStateRepository> memberWithdrawalStateRepository;
    private final ObjectProvider<MemberIdentityCurrentness> memberIdentityCurrentness;

    public MemberApplicationService(AuthenticatedIdentityProvider authenticatedIdentityProvider,
            MemberIdentityLinkRepository memberIdentityLinkRepository, MemberRepository memberRepository,
            ObjectProvider<MemberWithdrawalStateRepository> memberWithdrawalStateRepository,
            ObjectProvider<MemberIdentityCurrentness> memberIdentityCurrentness) {
        this.authenticatedIdentityProvider = authenticatedIdentityProvider;
        this.memberIdentityLinkRepository = memberIdentityLinkRepository;
        this.memberRepository = memberRepository;
        this.memberWithdrawalStateRepository = memberWithdrawalStateRepository;
        this.memberIdentityCurrentness = memberIdentityCurrentness;
    }

    @PreAuthorize("""
            hasAuthority('SCOPE_member.read') \
            and authentication instanceof T(com.netakiryosuke.member.security.VerifiedCustomerAuthentication)""")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Member lookup(UUID memberId) {
        AuthenticatedIdentityProvider.VerifiedCustomer customer = authenticatedIdentityProvider.current();
        return lookupOwnedMember(customer.identity(), memberId);
    }

    @PreAuthorize("""
            hasAuthority('SCOPE_member.read') \
            and authentication instanceof T(com.netakiryosuke.member.security.VerifiedCustomerAuthentication)""")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<VerifiedEmail> lookupVerifiedEmail(UUID memberId) {
        AuthenticatedIdentityProvider.VerifiedCustomer customer = authenticatedIdentityProvider.current();
        lookupOwnedMember(customer.identity(), memberId);
        return Optional.of(customer.verifiedEmail());
    }

    @PreAuthorize("""
            isAuthenticated() and authentication instanceof T(com.netakiryosuke.member.security.VerifiedMemberMachineAuthentication) \
            and hasAnyAuthority('SCOPE_ec.member.eligibility', 'SCOPE_point.member.eligibility')""")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MemberEligibility lookupEligibility(UUID memberId) {
        MemberWithdrawalStateRepository withdrawalStateRepository = memberWithdrawalStateRepository.getIfAvailable();
        MemberIdentityCurrentness identityCurrentness = memberIdentityCurrentness.getIfAvailable();
        if (withdrawalStateRepository == null || identityCurrentness == null) {
            throw new IdentityUnavailableException();
        }
        Member member = memberRepository.findById(memberId).orElseThrow(MemberNotFoundException::new);
        if (member instanceof Member.Withdrawn || withdrawalStateRepository.existsByMemberIdAndStatusIn(member.id(),
                Set.of(WithdrawalRequestStatus.PREPARING, WithdrawalRequestStatus.ABORTING))) {
            return MemberEligibility.denied(member.id(), member.version());
        }
        MemberIdentityLink link = memberIdentityLinkRepository.findByMemberId(member.id())
                .filter(identityLink -> member.id().equals(identityLink.memberId()))
                .orElseThrow(IdentityUnavailableException::new);
        return MemberEligibility.evaluate(member, false, identityCurrentness.isActiveAndVerified(link));
    }

    private Member lookupOwnedMember(AuthenticatedIdentity identity, UUID memberId) {
        UUID ownMemberId = memberIdentityLinkRepository.findByIssuerAndSubject(identity.issuer(), identity.subject())
                .filter(link -> Objects.equals(link.memberId(), memberId))
                .orElseThrow(MemberNotFoundException::new)
                .memberId();
        Member member = memberRepository.findById(ownMemberId).orElseThrow(IdentityUnavailableException::new);
        if (member instanceof Member.Withdrawn) {
            throw new AccessDeniedException("退会済みの会員は利用できません");
        }
        return member;
    }
}
