package com.netakiryosuke.member.application.service;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.repository.MemberIdentityLinkRepository;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.valueobject.VerifiedEmail;
import com.netakiryosuke.member.security.AuthenticatedIdentity;
import com.netakiryosuke.member.security.AuthenticatedIdentityProvider;
import com.netakiryosuke.member.security.IdentityUnavailableException;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.annotation.RequestScope;

@Component
@RequestScope
@ConditionalOnProperty(prefix = "member.security.customer", name = "issuer")
class CustomerMemberLookup {
    private final AuthenticatedIdentityProvider authenticatedIdentityProvider;
    private final MemberIdentityLinkRepository memberIdentityLinkRepository;
    private final MemberRepository memberRepository;
    private final TransactionTemplate readTransaction;
    private Member resolvedMember;
    private VerifiedEmail resolvedEmail;

    CustomerMemberLookup(AuthenticatedIdentityProvider authenticatedIdentityProvider,
            MemberIdentityLinkRepository memberIdentityLinkRepository, MemberRepository memberRepository,
            PlatformTransactionManager transactionManager) {
        this.authenticatedIdentityProvider = authenticatedIdentityProvider;
        this.memberIdentityLinkRepository = memberIdentityLinkRepository;
        this.memberRepository = memberRepository;
        this.readTransaction = new TransactionTemplate(transactionManager);
        readTransaction.setReadOnly(true);
        readTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    public Member lookup(UUID memberId) {
        if (resolvedMember != null) {
            if (!resolvedMember.id().equals(memberId)) {
                throw new MemberNotFoundException();
            }
            return resolvedMember;
        }

        // 一つのHTTP応答は同じ現在資格確認・DBスナップショットを使用する。
        AuthenticatedIdentityProvider.VerifiedCustomer customer = authenticatedIdentityProvider.current();
        VerifiedEmail verifiedEmail;
        try {
            verifiedEmail = new VerifiedEmail(customer.verifiedEmail());
        } catch (IllegalArgumentException exception) {
            throw new IdentityUnavailableException();
        }
        Member member = readTransaction.execute(status -> lookupOwnedMember(customer.identity(), memberId));
        if (member == null) {
            throw new IdentityUnavailableException();
        }
        resolvedMember = member;
        resolvedEmail = verifiedEmail;
        return member;
    }

    public VerifiedEmail lookupVerifiedEmail(UUID memberId) {
        lookup(memberId);
        return resolvedEmail;
    }

    private Member lookupOwnedMember(AuthenticatedIdentity identity, UUID memberId) {
        UUID ownMemberId = memberIdentityLinkRepository.findByIssuerAndSubject(identity.issuer(), identity.subject())
                .filter(link -> link.memberId().equals(memberId))
                .orElseThrow(MemberNotFoundException::new)
                .memberId();
        return memberRepository.findById(ownMemberId).orElseThrow(IdentityUnavailableException::new);
    }
}
