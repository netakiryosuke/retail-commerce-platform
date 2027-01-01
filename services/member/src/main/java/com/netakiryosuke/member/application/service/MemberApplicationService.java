package com.netakiryosuke.member.application.service;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.repository.MemberIdentityLinkRepository;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.valueobject.VerifiedEmail;
import com.netakiryosuke.member.security.AuthenticatedIdentity;
import com.netakiryosuke.member.security.AuthenticatedIdentityProvider;
import com.netakiryosuke.member.security.IdentityUnavailableException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ConditionalOnProperty(prefix = "member.security.customer", name = "issuer")
public class MemberApplicationService {
    private final AuthenticatedIdentityProvider authenticatedIdentityProvider;
    private final MemberIdentityLinkRepository memberIdentityLinkRepository;
    private final MemberRepository memberRepository;
    private final TransactionTemplate readTransaction;

    public MemberApplicationService(AuthenticatedIdentityProvider authenticatedIdentityProvider,
            MemberIdentityLinkRepository memberIdentityLinkRepository, MemberRepository memberRepository,
            PlatformTransactionManager transactionManager) {
        this.authenticatedIdentityProvider = authenticatedIdentityProvider;
        this.memberIdentityLinkRepository = memberIdentityLinkRepository;
        this.memberRepository = memberRepository;
        this.readTransaction = new TransactionTemplate(transactionManager);
        readTransaction.setReadOnly(true);
        readTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @PreAuthorize("hasAuthority('SCOPE_member.read')")
    public Member lookup(UUID memberId) {
        AuthenticatedIdentityProvider.VerifiedCustomer customer = authenticatedIdentityProvider.current();
        return readOwnedMember(customer.identity(), memberId);
    }

    @PreAuthorize("hasAuthority('SCOPE_member.read')")
    public Optional<VerifiedEmail> lookupVerifiedEmail(UUID memberId) {
        AuthenticatedIdentityProvider.VerifiedCustomer customer = authenticatedIdentityProvider.current();
        readOwnedMember(customer.identity(), memberId);
        return Optional.of(customer.verifiedEmail());
    }

    private Member readOwnedMember(AuthenticatedIdentity identity, UUID memberId) {
        // IdPへの通信中にDB接続を保持しないため、現在資格確認の後でトランザクションを開始する。
        Member member = readTransaction.execute(status -> lookupOwnedMember(identity, memberId));
        if (member == null) {
            throw new IdentityUnavailableException();
        }
        return member;
    }

    private Member lookupOwnedMember(AuthenticatedIdentity identity, UUID memberId) {
        UUID ownMemberId = memberIdentityLinkRepository.findByIssuerAndSubject(identity.issuer(), identity.subject())
                .filter(link -> Objects.equals(link.memberId(), memberId))
                .orElseThrow(MemberNotFoundException::new)
                .memberId();
        return memberRepository.findById(ownMemberId).orElseThrow(IdentityUnavailableException::new);
    }
}
