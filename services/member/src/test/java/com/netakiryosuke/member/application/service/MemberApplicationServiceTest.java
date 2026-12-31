package com.netakiryosuke.member.application.service;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import com.netakiryosuke.member.domain.repository.MemberIdentityLinkRepository;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.VerifiedEmail;
import com.netakiryosuke.member.security.AuthenticatedIdentity;
import com.netakiryosuke.member.security.AuthenticatedIdentityProvider;
import com.netakiryosuke.member.security.IdentityUnavailableException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

class MemberApplicationServiceTest {
    private static final String ISSUER = "https://id.example.test/realms/customer";
    private static final String SUBJECT = "fixture-customer";
    private final UUID memberId = UUID.randomUUID();
    private final Member member = new Member.Provisional(memberId, UUID.randomUUID(), 0,
            new Consent("2026-12", Instant.EPOCH));
    private final AuthenticatedIdentityProvider identityProvider = Mockito.mock(AuthenticatedIdentityProvider.class);
    private final MemberIdentityLinkRepository identityRepository = Mockito.mock(MemberIdentityLinkRepository.class);
    private final MemberRepository memberRepository = Mockito.mock(MemberRepository.class);
    private final PlatformTransactionManager transactionManager = Mockito.mock(PlatformTransactionManager.class);
    private final TransactionStatus transactionStatus = Mockito.mock(TransactionStatus.class);
    private final MemberApplicationService service = new MemberApplicationService(identityProvider, identityRepository,
            memberRepository, transactionManager);

    @Test
    @DisplayName("検証済issuerとsubjectから本人会員の照会だけを許可する")
    void lookupOwnMember() {
        // Given
        Mockito.when(identityProvider.current()).thenReturn(customer());
        stubTransaction();
        Mockito.when(identityRepository.findByIssuerAndSubject(ISSUER, SUBJECT))
                .thenReturn(Optional.of(new MemberIdentityLink(ISSUER, SUBJECT, memberId)));
        Mockito.when(memberRepository.findById(memberId)).thenReturn(Optional.of(member));
        // When
        Member result = service.lookup(memberId);
        String email = service.lookupVerifiedEmail(memberId).orElseThrow().value();
        // Then
        Assertions.assertThat(result).isEqualTo(member);
        Assertions.assertThat(email).isEqualTo("fixture@example.test");
        ArgumentCaptor<TransactionDefinition> definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        InOrder order = Mockito.inOrder(identityProvider, transactionManager, identityRepository, memberRepository);
        order.verify(identityProvider).current();
        order.verify(transactionManager).getTransaction(definition.capture());
        order.verify(identityRepository).findByIssuerAndSubject(ISSUER, SUBJECT);
        order.verify(memberRepository).findById(memberId);
        order.verify(transactionManager).commit(transactionStatus);
        Assertions.assertThat(definition.getValue().isReadOnly()).isTrue();
        Assertions.assertThat(definition.getValue().getIsolationLevel())
                .isEqualTo(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        Mockito.verifyNoMoreInteractions(identityProvider, transactionManager, identityRepository, memberRepository);
    }

    @Test
    @DisplayName("他人のmemberIdを指定しても本人以外のRepository参照を行わない")
    void rejectDifferentMember() {
        // Given
        Mockito.when(identityProvider.current()).thenReturn(customer());
        stubTransaction();
        Mockito.when(identityRepository.findByIssuerAndSubject(ISSUER, SUBJECT))
                .thenReturn(Optional.of(new MemberIdentityLink(ISSUER, SUBJECT, memberId)));
        // When
        Throwable failure = Assertions.catchThrowable(() -> service.lookup(UUID.randomUUID()));
        // Then
        Assertions.assertThat(failure).isInstanceOf(MemberNotFoundException.class);
        Mockito.verify(transactionManager).rollback(transactionStatus);
        Mockito.verifyNoInteractions(memberRepository);
    }

    @Test
    @DisplayName("認証済でも会員対応行がなければ未登録として404にする")
    void authenticatedWithoutMembership() {
        // Given
        Mockito.when(identityProvider.current()).thenReturn(customer());
        stubTransaction();
        Mockito.when(identityRepository.findByIssuerAndSubject(ISSUER, SUBJECT)).thenReturn(Optional.empty());
        // When
        Throwable failure = Assertions.catchThrowable(() -> service.lookup(memberId));
        // Then
        Assertions.assertThat(failure).isInstanceOf(MemberNotFoundException.class);
        Mockito.verify(transactionManager).rollback(transactionStatus);
        Mockito.verifyNoInteractions(memberRepository);
    }

    @Test
    @DisplayName("認証基盤の現在状態が不明ならDBに触れない")
    void currentIdentityUnavailable() {
        // Given
        Mockito.when(identityProvider.current()).thenThrow(new IdentityUnavailableException());
        // When
        Throwable failure = Assertions.catchThrowable(() -> service.lookup(memberId));
        // Then
        Assertions.assertThat(failure).isInstanceOf(IdentityUnavailableException.class);
        Mockito.verifyNoInteractions(transactionManager, identityRepository, memberRepository);
    }

    @Test
    @DisplayName("取得済み本人と別の対象を同じHTTP応答で要求してもキャッシュを開示しない")
    void rejectOtherTargetAfterLookup() {
        // Given
        Mockito.when(identityProvider.current()).thenReturn(customer());
        stubTransaction();
        Mockito.when(identityRepository.findByIssuerAndSubject(ISSUER, SUBJECT))
                .thenReturn(Optional.of(new MemberIdentityLink(ISSUER, SUBJECT, memberId)));
        Mockito.when(memberRepository.findById(memberId)).thenReturn(Optional.of(member));
        service.lookup(memberId);
        // When
        Throwable failure = Assertions.catchThrowable(() -> service.lookupVerifiedEmail(UUID.randomUUID()));
        // Then
        Assertions.assertThat(failure).isInstanceOf(MemberNotFoundException.class);
        Mockito.verify(identityProvider).current();
        Mockito.verify(transactionManager).getTransaction(Mockito.any(TransactionDefinition.class));
        Mockito.verify(identityRepository).findByIssuerAndSubject(ISSUER, SUBJECT);
        Mockito.verify(memberRepository).findById(memberId);
        Mockito.verify(transactionManager).commit(transactionStatus);
        Mockito.verifyNoMoreInteractions(identityProvider, transactionManager, identityRepository, memberRepository);
    }

    @Test
    @DisplayName("メールを先に取得しても同じ本人会員スナップショットを共有する")
    void emailFirstUsesSameSnapshot() {
        // Given
        AuthenticatedIdentityProvider.VerifiedCustomer current = customer();
        Mockito.when(identityProvider.current()).thenReturn(current);
        stubTransaction();
        Mockito.when(identityRepository.findByIssuerAndSubject(ISSUER, SUBJECT))
                .thenReturn(Optional.of(new MemberIdentityLink(ISSUER, SUBJECT, memberId)));
        Mockito.when(memberRepository.findById(memberId)).thenReturn(Optional.of(member));

        // When
        VerifiedEmail verifiedEmail = service.lookupVerifiedEmail(memberId).orElseThrow();
        Member result = service.lookup(memberId);
        Member repeatedResult = service.lookup(memberId);

        // Then
        Assertions.assertThat(verifiedEmail).isSameAs(current.verifiedEmail());
        Assertions.assertThat(result).isSameAs(member);
        Assertions.assertThat(repeatedResult).isSameAs(member);
        Mockito.verify(identityProvider).current();
        Mockito.verify(transactionManager).getTransaction(Mockito.any(TransactionDefinition.class));
        Mockito.verify(identityRepository).findByIssuerAndSubject(ISSUER, SUBJECT);
        Mockito.verify(memberRepository).findById(memberId);
        Mockito.verify(transactionManager).commit(transactionStatus);
        Mockito.verifyNoMoreInteractions(identityProvider, transactionManager, identityRepository, memberRepository);
    }

    private void stubTransaction() {
        Mockito.when(transactionManager.getTransaction(Mockito.any(TransactionDefinition.class))).thenReturn(transactionStatus);
    }

    private AuthenticatedIdentityProvider.VerifiedCustomer customer() {
        return new AuthenticatedIdentityProvider.VerifiedCustomer(
                new AuthenticatedIdentity(ISSUER, SUBJECT), new VerifiedEmail("fixture@example.test"));
    }
}
