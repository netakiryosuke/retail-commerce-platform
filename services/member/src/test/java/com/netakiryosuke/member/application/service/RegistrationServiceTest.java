package com.netakiryosuke.member.application.service;

import com.netakiryosuke.member.application.port.contract.VerifiedIdentity;
import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import com.netakiryosuke.member.domain.exception.MemberCodeConflictException;
import com.netakiryosuke.member.domain.repository.MemberIdentityLinkRepository;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
import java.time.Instant;
import java.time.LocalDate;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

class RegistrationServiceTest {
    private final MemberRepository memberRepository = Mockito.mock(MemberRepository.class);
    private final MemberIdentityLinkRepository memberIdentityLinkRepository =
            Mockito.mock(MemberIdentityLinkRepository.class);
    private final RegistrationService registrationService =
            new RegistrationService(memberRepository, memberIdentityLinkRepository);
    private final VerifiedIdentity identity = new VerifiedIdentity("customer", "subject");
    private final Consent consent = new Consent("v1", Instant.EPOCH);
    private final Profile profile = new Profile("氏名", "カナ", LocalDate.of(2000, 1, 1), "000", "住所", null);

    @Test
    @DisplayName("仮登録した会員を認証主体と紐付ける")
    void provisional() {
        // Given
        Mockito.when(memberRepository.save(Mockito.any(Member.class))).thenAnswer(invocation -> invocation.getArgument(0));
        // When
        Member result = registrationService.registerProvisional(identity, consent);
        // Then
        Assertions.assertThat(result).isInstanceOf(Member.Provisional.class);
        Assertions.assertThat(result.version()).isZero();
        Assertions.assertThat(result.registrationConsent()).isEqualTo(consent);
        Assertions.assertThat(result.id()).isNotEqualTo(result.code());
        Mockito.verify(memberIdentityLinkRepository)
                .save(new MemberIdentityLink(identity.issuer(), identity.subject(), result.id()));
    }

    @Test
    @DisplayName("直接本登録ではプロフィールと登録同意を保存する")
    void full() {
        // Given
        Mockito.when(memberRepository.save(Mockito.any(Member.class))).thenAnswer(invocation -> invocation.getArgument(0));
        // When
        Member result = registrationService.registerFull(identity, consent, profile);
        // Then
        Assertions.assertThat(result).isInstanceOf(Member.Full.class);
        Assertions.assertThat(((Member.Full) result).profile()).isEqualTo(profile);
        Assertions.assertThat(result.registrationConsent()).isEqualTo(consent);
        Mockito.verify(memberIdentityLinkRepository)
                .save(new MemberIdentityLink(identity.issuer(), identity.subject(), result.id()));
    }

    @Test
    @DisplayName("会員コードが衝突したときだけコードを変更して再試行する")
    void retry() {
        // Given
        Mockito.when(memberRepository.save(Mockito.any(Member.class))).thenThrow(new MemberCodeConflictException())
                .thenAnswer(invocation -> invocation.getArgument(0));
        ArgumentCaptor<Member> attempts = ArgumentCaptor.forClass(Member.class);
        // When
        Member result = registrationService.registerProvisional(identity, consent);
        // Then
        Mockito.verify(memberRepository, Mockito.times(2)).save(attempts.capture());
        Assertions.assertThat(attempts.getAllValues().getFirst().id()).isEqualTo(result.id());
        Assertions.assertThat(attempts.getAllValues().getFirst().code()).isNotEqualTo(result.code());
        Mockito.verify(memberIdentityLinkRepository)
                .save(new MemberIdentityLink(identity.issuer(), identity.subject(), result.id()));
    }

    @Test
    @DisplayName("コード生成が三回衝突すると認証主体を紐付けずに失敗する")
    void retryExhausted() {
        // Given
        Mockito.when(memberRepository.save(Mockito.any(Member.class))).thenThrow(new MemberCodeConflictException());
        // When
        // Then
        Assertions.assertThatThrownBy(() -> registrationService.registerProvisional(identity, consent))
                .isInstanceOf(MemberCodeConflictException.class);
        Mockito.verify(memberRepository, Mockito.times(3)).save(Mockito.any(Member.class));
        Mockito.verifyNoInteractions(memberIdentityLinkRepository);
    }

    @Test
    @DisplayName("昇格時は認証主体の既存会員を更新して識別子を維持する")
    void promote() {
        // Given
        Member initial = new Member.Provisional(UUID.randomUUID(), UUID.randomUUID(), 0, consent);
        Mockito.when(memberIdentityLinkRepository.findByIssuerAndSubject(identity.issuer(), identity.subject()))
                .thenReturn(Optional.of(new MemberIdentityLink(identity.issuer(), identity.subject(), initial.id())));
        Mockito.when(memberRepository.findById(initial.id())).thenReturn(Optional.of(initial));
        Mockito.when(memberRepository.save(Mockito.any(Member.class))).thenAnswer(invocation -> invocation.getArgument(0));
        // When
        Member.Full result = registrationService.promote(identity, 0, profile);
        // Then
        Assertions.assertThat(result).isEqualTo(initial.promote(0, profile));
        Mockito.verify(memberRepository).save(result);
        Mockito.verify(memberIdentityLinkRepository, Mockito.never()).save(Mockito.any());
    }

    @Test
    @DisplayName("古い版の昇格は保存を呼び出さない")
    void staleVersion() {
        // Given
        Member initial = new Member.Provisional(UUID.randomUUID(), UUID.randomUUID(), 0, consent);
        Mockito.when(memberIdentityLinkRepository.findByIssuerAndSubject(identity.issuer(), identity.subject()))
                .thenReturn(Optional.of(new MemberIdentityLink(identity.issuer(), identity.subject(), initial.id())));
        Mockito.when(memberRepository.findById(initial.id())).thenReturn(Optional.of(initial));
        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> registrationService.promote(identity, 1, profile));
        Mockito.verify(memberRepository, Mockito.never()).save(Mockito.any());
    }

    @Test
    @DisplayName("紐付けが存在しない認証主体は会員を照会せずに昇格を拒否する")
    void unlinkedIdentity() {
        // Given
        Mockito.when(memberIdentityLinkRepository.findByIssuerAndSubject(identity.issuer(), identity.subject()))
                .thenReturn(Optional.empty());
        // When
        // Then
        Assertions.assertThatThrownBy(() -> registrationService.promote(identity, 0, profile))
                .isInstanceOf(NoSuchElementException.class);
        Mockito.verifyNoInteractions(memberRepository);
        Mockito.verify(memberIdentityLinkRepository, Mockito.never()).save(Mockito.any());
    }
}
