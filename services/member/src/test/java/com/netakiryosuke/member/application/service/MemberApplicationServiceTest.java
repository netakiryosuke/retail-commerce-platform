package com.netakiryosuke.member.application.service;

import com.netakiryosuke.member.application.port.MemberIdentityCurrentness;
import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.entity.MemberEligibility;
import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import com.netakiryosuke.member.domain.repository.MemberIdentityLinkRepository;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.repository.MemberWithdrawalStateRepository;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.VerifiedEmail;
import com.netakiryosuke.member.domain.valueobject.WithdrawalRequestStatus;
import com.netakiryosuke.member.security.AuthenticatedIdentity;
import com.netakiryosuke.member.security.AuthenticatedIdentityProvider;
import com.netakiryosuke.member.security.IdentityUnavailableException;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;

class MemberApplicationServiceTest {
    private static final String ISSUER = "https://id.example.test/realms/customer";
    private static final String SUBJECT = "fixture-customer";
    private final UUID memberId = UUID.randomUUID();
    private final Member member = new Member.Provisional(memberId, UUID.randomUUID(), 0,
            new Consent("2026-12", Instant.EPOCH));
    private final AuthenticatedIdentityProvider identityProvider = Mockito.mock(AuthenticatedIdentityProvider.class);
    private final MemberIdentityLinkRepository identityRepository = Mockito.mock(MemberIdentityLinkRepository.class);
    private final MemberRepository memberRepository = Mockito.mock(MemberRepository.class);
    private final MemberApplicationService service = new MemberApplicationService(identityProvider, identityRepository,
            memberRepository, provider(null), provider(null));

    @Test
    @DisplayName("検証済issuerとsubjectから本人会員の照会だけを許可する")
    void lookupOwnMember() {
        // Given
        Mockito.when(identityProvider.current()).thenReturn(customer());
        Mockito.when(identityRepository.findByIssuerAndSubject(ISSUER, SUBJECT))
                .thenReturn(Optional.of(new MemberIdentityLink(ISSUER, SUBJECT, memberId)));
        Mockito.when(memberRepository.findById(memberId)).thenReturn(Optional.of(member));
        // When
        Member result = service.lookup(memberId);
        String email = service.lookupVerifiedEmail(memberId).orElseThrow().value();
        // Then
        Assertions.assertThat(result).isEqualTo(member);
        Assertions.assertThat(email).isEqualTo("fixture@example.test");
        InOrder order = Mockito.inOrder(identityProvider, identityRepository, memberRepository);
        order.verify(identityProvider).current();
        order.verify(identityRepository).findByIssuerAndSubject(ISSUER, SUBJECT);
        order.verify(memberRepository).findById(memberId);
        order.verify(identityProvider).current();
        order.verify(identityRepository).findByIssuerAndSubject(ISSUER, SUBJECT);
        order.verify(memberRepository).findById(memberId);
        Mockito.verifyNoMoreInteractions(identityProvider, identityRepository, memberRepository);
    }

    @Test
    @DisplayName("他人のmemberIdを指定しても本人以外のRepository参照を行わない")
    void rejectDifferentMember() {
        // Given
        Mockito.when(identityProvider.current()).thenReturn(customer());
        Mockito.when(identityRepository.findByIssuerAndSubject(ISSUER, SUBJECT))
                .thenReturn(Optional.of(new MemberIdentityLink(ISSUER, SUBJECT, memberId)));
        // When
        Throwable failure = Assertions.catchThrowable(() -> service.lookup(UUID.randomUUID()));
        // Then
        Assertions.assertThat(failure).isInstanceOf(MemberNotFoundException.class);
        Mockito.verifyNoInteractions(memberRepository);
    }

    @Test
    @DisplayName("認証済でも会員対応行がなければ未登録として404にする")
    void authenticatedWithoutMembership() {
        // Given
        Mockito.when(identityProvider.current()).thenReturn(customer());
        Mockito.when(identityRepository.findByIssuerAndSubject(ISSUER, SUBJECT)).thenReturn(Optional.empty());
        // When
        Throwable failure = Assertions.catchThrowable(() -> service.lookup(memberId));
        // Then
        Assertions.assertThat(failure).isInstanceOf(MemberNotFoundException.class);
        Mockito.verifyNoInteractions(memberRepository);
    }

    @Test
    @DisplayName("検証済み認証コンテキストがなければDBを参照しない")
    void currentIdentityUnavailable() {
        // Given
        Mockito.when(identityProvider.current()).thenThrow(new AccessDeniedException("fixture denied"));
        // When
        Throwable failure = Assertions.catchThrowable(() -> service.lookup(memberId));
        // Then
        Assertions.assertThat(failure).isInstanceOf(AccessDeniedException.class);
        Mockito.verifyNoInteractions(identityRepository, memberRepository);
    }

    @Test
    @DisplayName("本人照会後に別の対象を指定しても所有者を再確認して拒否する")
    void rejectOtherTargetAfterLookup() {
        // Given
        Mockito.when(identityProvider.current()).thenReturn(customer());
        Mockito.when(identityRepository.findByIssuerAndSubject(ISSUER, SUBJECT))
                .thenReturn(Optional.of(new MemberIdentityLink(ISSUER, SUBJECT, memberId)));
        Mockito.when(memberRepository.findById(memberId)).thenReturn(Optional.of(member));
        service.lookup(memberId);
        // When
        Throwable failure = Assertions.catchThrowable(() -> service.lookupVerifiedEmail(UUID.randomUUID()));
        // Then
        Assertions.assertThat(failure).isInstanceOf(MemberNotFoundException.class);
        Mockito.verify(identityProvider, Mockito.times(2)).current();
        Mockito.verify(identityRepository, Mockito.times(2)).findByIssuerAndSubject(ISSUER, SUBJECT);
        Mockito.verify(memberRepository).findById(memberId);
        Mockito.verifyNoMoreInteractions(identityProvider, identityRepository, memberRepository);
    }

    @Test
    @DisplayName("同じApplicationServiceでも別主体の本人照会とメールは独立して認可する")
    void distinctSubjectsNeverShareState() {
        // Given
        AuthenticatedIdentityProvider.VerifiedCustomer firstCustomer = customer();
        String secondSubject = "second-fixture-customer";
        AuthenticatedIdentityProvider.VerifiedCustomer secondCustomer =
                new AuthenticatedIdentityProvider.VerifiedCustomer(
                        new AuthenticatedIdentity(ISSUER, secondSubject), new VerifiedEmail("second@example.test"));
        UUID secondId = UUID.randomUUID();
        Member secondMember = new Member.Provisional(secondId, UUID.randomUUID(), 0,
                new Consent("2026-12", Instant.EPOCH));
        Mockito.when(identityProvider.current()).thenReturn(firstCustomer, secondCustomer, secondCustomer);
        Mockito.when(identityRepository.findByIssuerAndSubject(ISSUER, SUBJECT))
                .thenReturn(Optional.of(new MemberIdentityLink(ISSUER, SUBJECT, memberId)));
        Mockito.when(identityRepository.findByIssuerAndSubject(ISSUER, secondSubject))
                .thenReturn(Optional.of(new MemberIdentityLink(ISSUER, secondSubject, secondId)));
        Mockito.when(memberRepository.findById(memberId)).thenReturn(Optional.of(member));
        Mockito.when(memberRepository.findById(secondId)).thenReturn(Optional.of(secondMember));

        // When
        Member firstResult = service.lookup(memberId);
        Member secondResult = service.lookup(secondId);
        VerifiedEmail secondEmail = service.lookupVerifiedEmail(secondId).orElseThrow();

        // Then
        Assertions.assertThat(firstResult).isSameAs(member);
        Assertions.assertThat(secondResult).isSameAs(secondMember);
        Assertions.assertThat(secondEmail).isEqualTo(secondCustomer.verifiedEmail());
        Mockito.verify(identityProvider, Mockito.times(3)).current();
        Mockito.verify(identityRepository).findByIssuerAndSubject(ISSUER, SUBJECT);
        Mockito.verify(identityRepository, Mockito.times(2)).findByIssuerAndSubject(ISSUER, secondSubject);
        Mockito.verify(memberRepository).findById(memberId);
        Mockito.verify(memberRepository, Mockito.times(2)).findById(secondId);
    }

    @Test
    @DisplayName("次の呼び出しに検証済み認証コンテキストがなければ以前のメールを返さない")
    void emailRequiresCurrentContext() {
        // Given
        Mockito.when(identityProvider.current()).thenReturn(customer()).thenThrow(new AccessDeniedException("fixture denied"));
        Mockito.when(identityRepository.findByIssuerAndSubject(ISSUER, SUBJECT))
                .thenReturn(Optional.of(new MemberIdentityLink(ISSUER, SUBJECT, memberId)));
        Mockito.when(memberRepository.findById(memberId)).thenReturn(Optional.of(member));
        service.lookup(memberId);

        // When
        Throwable failure = Assertions.catchThrowable(() -> service.lookupVerifiedEmail(memberId));

        // Then
        Assertions.assertThat(failure).isInstanceOf(AccessDeniedException.class);
        Mockito.verify(identityProvider, Mockito.times(2)).current();
        Mockito.verify(identityRepository).findByIssuerAndSubject(ISSUER, SUBJECT);
        Mockito.verify(memberRepository).findById(memberId);
    }

    @Test
    @DisplayName("資格照会の正本が未配備の場合は会員状態を推測せずに拒否する")
    void eligibilityUnavailableWithoutDependencies() {
        // Given
        // When
        Throwable failure = Assertions.catchThrowable(() -> service.lookupEligibility(memberId));
        // Then
        Assertions.assertThat(failure).isInstanceOf(IdentityUnavailableException.class);
        Mockito.verifyNoInteractions(identityProvider, identityRepository, memberRepository);
    }

    @Test
    @DisplayName("退会正本またはIdP正本の一方でも未配備なら拒否する")
    void eligibilityUnavailableWithoutEitherDependency() {
        // Given
        MemberWithdrawalStateRepository withdrawals = Mockito.mock(MemberWithdrawalStateRepository.class);
        MemberIdentityCurrentness currentness = Mockito.mock(MemberIdentityCurrentness.class);
        MemberApplicationService noWithdrawal = new MemberApplicationService(identityProvider, identityRepository,
                memberRepository, provider(null), provider(currentness));
        MemberApplicationService noCurrentness = new MemberApplicationService(identityProvider, identityRepository,
                memberRepository, provider(withdrawals), provider(null));
        // When
        Throwable unavailableWithdrawal = Assertions.catchThrowable(() -> noWithdrawal.lookupEligibility(memberId));
        Throwable unavailableCurrentness = Assertions.catchThrowable(() -> noCurrentness.lookupEligibility(memberId));
        // Then
        Assertions.assertThat(unavailableWithdrawal).isInstanceOf(IdentityUnavailableException.class);
        Assertions.assertThat(unavailableCurrentness).isInstanceOf(IdentityUnavailableException.class);
        Mockito.verifyNoInteractions(identityProvider, identityRepository, memberRepository, withdrawals, currentness);
    }

    @Test
    @DisplayName("仮会員の現在資格は対象リンクと退会調整を照合して算出する")
    void eligibilityForProvisional() {
        // Given
        MemberWithdrawalStateRepository withdrawals = Mockito.mock(MemberWithdrawalStateRepository.class);
        MemberIdentityCurrentness currentness = Mockito.mock(MemberIdentityCurrentness.class);
        MemberApplicationService candidate = new MemberApplicationService(identityProvider, identityRepository,
                memberRepository, provider(withdrawals), provider(currentness));
        MemberIdentityLink link = new MemberIdentityLink(ISSUER, SUBJECT, memberId);
        Mockito.when(memberRepository.findById(memberId)).thenReturn(Optional.of(member));
        Mockito.when(identityRepository.findByMemberId(memberId)).thenReturn(Optional.of(link));
        Mockito.when(currentness.isActiveAndVerified(link)).thenReturn(true);
        // When
        MemberEligibility result = candidate.lookupEligibility(memberId);
        // Then
        Assertions.assertThat(result).isEqualTo(new MemberEligibility(memberId, true, true, false, 0));
        InOrder order = Mockito.inOrder(memberRepository, withdrawals, identityRepository, currentness);
        order.verify(memberRepository).findById(memberId);
        order.verify(withdrawals).existsByMemberIdAndStatusIn(memberId, Set.of(WithdrawalRequestStatus.PREPARING, WithdrawalRequestStatus.ABORTING));
        order.verify(identityRepository).findByMemberId(memberId);
        order.verify(currentness).isActiveAndVerified(link);
        Mockito.verifyNoInteractions(identityProvider);
    }

    @Test
    @DisplayName("退会調整中は全資格なしとしIdPを呼ばない")
    void eligibilityDuringWithdrawal() {
        // Given
        MemberWithdrawalStateRepository withdrawals = Mockito.mock(MemberWithdrawalStateRepository.class);
        MemberIdentityCurrentness currentness = Mockito.mock(MemberIdentityCurrentness.class);
        MemberApplicationService candidate = new MemberApplicationService(identityProvider, identityRepository,
                memberRepository, provider(withdrawals), provider(currentness));
        Mockito.when(memberRepository.findById(memberId)).thenReturn(Optional.of(member));
        Mockito.when(withdrawals.existsByMemberIdAndStatusIn(memberId, Set.of(WithdrawalRequestStatus.PREPARING, WithdrawalRequestStatus.ABORTING))).thenReturn(true);
        // When
        MemberEligibility result = candidate.lookupEligibility(memberId);
        // Then
        Assertions.assertThat(result).isEqualTo(MemberEligibility.denied(memberId, 0));
        Mockito.verifyNoInteractions(identityProvider, identityRepository, currentness);
    }

    @Test
    @DisplayName("会員ID未登録は404相当とし他の正本を参照しない")
    void eligibilityForUnknownMember() {
        // Given
        MemberWithdrawalStateRepository withdrawals = Mockito.mock(MemberWithdrawalStateRepository.class);
        MemberIdentityCurrentness currentness = Mockito.mock(MemberIdentityCurrentness.class);
        MemberApplicationService candidate = new MemberApplicationService(identityProvider, identityRepository,
                memberRepository, provider(withdrawals), provider(currentness));
        Mockito.when(memberRepository.findById(memberId)).thenReturn(Optional.empty());
        // When
        Throwable failure = Assertions.catchThrowable(() -> candidate.lookupEligibility(memberId));
        // Then
        Assertions.assertThat(failure).isInstanceOf(MemberNotFoundException.class);
        Mockito.verifyNoInteractions(withdrawals, currentness, identityRepository, identityProvider);
    }

    @Test
    @DisplayName("会員対応の欠落や別会員の対応を現在資格として採用しない")
    void eligibilityForMissingOrMismatchedLink() {
        // Given
        MemberWithdrawalStateRepository withdrawals = Mockito.mock(MemberWithdrawalStateRepository.class);
        MemberIdentityCurrentness currentness = Mockito.mock(MemberIdentityCurrentness.class);
        MemberApplicationService candidate = new MemberApplicationService(identityProvider, identityRepository,
                memberRepository, provider(withdrawals), provider(currentness));
        Mockito.when(memberRepository.findById(memberId)).thenReturn(Optional.of(member));
        Mockito.when(identityRepository.findByMemberId(memberId)).thenReturn(Optional.empty(),
                Optional.of(new MemberIdentityLink(ISSUER, SUBJECT, UUID.randomUUID())));
        // When
        Throwable missing = Assertions.catchThrowable(() -> candidate.lookupEligibility(memberId));
        Throwable mismatch = Assertions.catchThrowable(() -> candidate.lookupEligibility(memberId));
        // Then
        Assertions.assertThat(missing).isInstanceOf(IdentityUnavailableException.class);
        Assertions.assertThat(mismatch).isInstanceOf(IdentityUnavailableException.class);
        Mockito.verifyNoInteractions(currentness, identityProvider);
    }

    @Test
    @DisplayName("IdPで無効が確定した場合と照合不能を区別する")
    void eligibilityForDisabledOrUnavailableIdentity() {
        // Given
        MemberWithdrawalStateRepository withdrawals = Mockito.mock(MemberWithdrawalStateRepository.class);
        MemberIdentityCurrentness currentness = Mockito.mock(MemberIdentityCurrentness.class);
        MemberApplicationService candidate = new MemberApplicationService(identityProvider, identityRepository,
                memberRepository, provider(withdrawals), provider(currentness));
        MemberIdentityLink link = new MemberIdentityLink(ISSUER, SUBJECT, memberId);
        Mockito.when(memberRepository.findById(memberId)).thenReturn(Optional.of(member));
        Mockito.when(identityRepository.findByMemberId(memberId)).thenReturn(Optional.of(link));
        Mockito.when(currentness.isActiveAndVerified(link)).thenReturn(false)
                .thenThrow(new IdentityUnavailableException());
        // When
        MemberEligibility disabled = candidate.lookupEligibility(memberId);
        Throwable unavailable = Assertions.catchThrowable(() -> candidate.lookupEligibility(memberId));
        // Then
        Assertions.assertThat(disabled).isEqualTo(MemberEligibility.denied(memberId, 0));
        Assertions.assertThat(unavailable).isInstanceOf(IdentityUnavailableException.class);
    }


    @Test
    @DisplayName("旧主体と対応が残る退会済み会員に本人照会とメール照会を許可しない")
    void withdrawnOwnerRejected() {
        // Given
        Member.Withdrawn withdrawn = member.withdraw(0, Instant.EPOCH);
        Mockito.when(identityProvider.current()).thenReturn(customer());
        Mockito.when(identityRepository.findByIssuerAndSubject(ISSUER, SUBJECT))
                .thenReturn(Optional.of(new MemberIdentityLink(ISSUER, SUBJECT, memberId)));
        Mockito.when(memberRepository.findById(memberId)).thenReturn(Optional.of(withdrawn));

        // When
        // Then
        Assertions.assertThatThrownBy(() -> service.lookup(memberId)).isInstanceOf(AccessDeniedException.class);
        Assertions.assertThatThrownBy(() -> service.lookupVerifiedEmail(memberId)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("退会済みの資格照会は旧主体への対応やIdPがなくても全資格を拒否する")
    void eligibilityForWithdrawnMember() {
        // Given
        MemberWithdrawalStateRepository withdrawals = Mockito.mock(MemberWithdrawalStateRepository.class);
        MemberIdentityCurrentness currentness = Mockito.mock(MemberIdentityCurrentness.class);
        MemberApplicationService candidate = new MemberApplicationService(identityProvider, identityRepository,
                memberRepository, provider(withdrawals), provider(currentness));
        Mockito.when(memberRepository.findById(memberId)).thenReturn(Optional.of(member.withdraw(0, Instant.EPOCH)));

        // When
        MemberEligibility result = candidate.lookupEligibility(memberId);

        // Then
        Assertions.assertThat(result).isEqualTo(MemberEligibility.denied(memberId, 1));
        Mockito.verifyNoInteractions(withdrawals, currentness, identityProvider, identityRepository);
    }

    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = Mockito.mock();
        Mockito.when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }

    private AuthenticatedIdentityProvider.VerifiedCustomer customer() {
        return new AuthenticatedIdentityProvider.VerifiedCustomer(
                new AuthenticatedIdentity(ISSUER, SUBJECT), new VerifiedEmail("fixture@example.test"));
    }
}
