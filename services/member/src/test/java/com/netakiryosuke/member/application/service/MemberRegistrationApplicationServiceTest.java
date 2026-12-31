package com.netakiryosuke.member.application.service;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import com.netakiryosuke.member.domain.repository.MemberIdentityLinkRepository;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.IdempotencyKey;
import com.netakiryosuke.member.domain.valueobject.Profile;
import com.netakiryosuke.member.domain.valueobject.VerifiedEmail;
import com.netakiryosuke.member.security.AuthenticatedIdentity;
import com.netakiryosuke.member.security.AuthenticatedIdentityProvider;
import com.netakiryosuke.member.security.IdentityUnavailableException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class MemberRegistrationApplicationServiceTest {
    private final AuthenticatedIdentityProvider identityProvider = Mockito.mock(AuthenticatedIdentityProvider.class);
    private final MemberRegistrationOperations operations = Mockito.mock(MemberRegistrationOperations.class);
    private final RegistrationService registrationService = Mockito.mock(RegistrationService.class);
    private final MemberIdentityLinkRepository identityRepository = Mockito.mock(MemberIdentityLinkRepository.class);
    private final MemberRepository memberRepository = Mockito.mock(MemberRepository.class);
    private final MemberRegistrationApplicationService service = new MemberRegistrationApplicationService(
            identityProvider, operations, registrationService, identityRepository, memberRepository);

    private final AuthenticatedIdentity identity = new AuthenticatedIdentity("https://id.example.test/realms/customer", "fixture");
    private final Consent consent = new Consent("v1", Instant.EPOCH);
    private final Profile profile = new Profile("氏名", "カナ", LocalDate.of(2000, 1, 1), "000", "住所", null);
    private final IdempotencyKey key = new IdempotencyKey("fixture-operation-key");
    private final Member.Provisional provisional = new Member.Provisional(UUID.randomUUID(), UUID.randomUUID(), 0, consent);

    @Test
    @DisplayName("確認済み主体で仮会員を登録し同一の操作境界内で既登録を検査する")
    void provisionalRegistration() {
        // Given
        verifiedIdentity();
        freshProvisionalOperation();
        Mockito.when(registrationService.registerProvisional(identity, consent)).thenReturn(provisional);
        // When
        Member.Provisional result = service.register(consent, key);
        // Then
        Assertions.assertThat(result).isEqualTo(provisional);
        Mockito.verify(identityProvider).current();
        Mockito.verify(identityRepository).findByIssuerAndSubject(identity.issuer(), identity.subject());
        Mockito.verify(registrationService).registerProvisional(identity, consent);
    }

    @Test
    @DisplayName("仮登録なしで本会員を登録する")
    void fullRegistration() {
        // Given
        verifiedIdentity();
        Member.Full full = new Member.Full(provisional.id(), provisional.code(), 0, consent, profile);
        Mockito.when(operations.register(Mockito.eq(identity), Mockito.eq(key), Mockito.eq(consent),
                Mockito.eq(profile), Mockito.any())).thenAnswer(invocation ->
                        invocation.<Supplier<Member.Full>>getArgument(4).get());
        Mockito.when(registrationService.registerFull(identity, consent, profile)).thenReturn(full);
        // When
        Member.Full result = service.register(consent, profile, key);
        // Then
        Assertions.assertThat(result).isEqualTo(full);
        Mockito.verify(registrationService).registerFull(identity, consent, profile);
        Mockito.verify(registrationService, Mockito.never()).registerProvisional(Mockito.any(), Mockito.any());
    }

    @Test
    @DisplayName("操作境界が確定済み結果を返す再送では現在資格を再確認し再登録しない")
    void replayUsesExistingResult() {
        // Given
        verifiedIdentity();
        Mockito.when(operations.register(Mockito.eq(identity), Mockito.eq(key), Mockito.eq(consent),
                Mockito.any())).thenReturn(provisional);
        // When
        Member.Provisional result = service.register(consent, key);
        // Then
        Assertions.assertThat(result).isEqualTo(provisional);
        Mockito.verify(identityProvider).current();
        Mockito.verifyNoInteractions(registrationService, identityRepository, memberRepository);
    }

    @Test
    @DisplayName("新規操作として既登録の認証主体を受け付けない")
    void existingIdentityConflicts() {
        // Given
        verifiedIdentity();
        freshProvisionalOperation();
        linked(provisional.id());
        // When
        Throwable failure = Assertions.catchThrowable(() -> service.register(consent, key));
        // Then
        Assertions.assertThat(failure).isInstanceOf(MemberRegistrationConflictException.class);
        Mockito.verifyNoInteractions(registrationService, memberRepository);
    }

    @Test
    @DisplayName("現在資格を確認できない場合は登録・昇格・冪等結果取得をしない")
    void currentIdentityUnavailable() {
        // Given
        Mockito.when(identityProvider.current()).thenThrow(new IdentityUnavailableException());
        // When
        Throwable registrationFailure = Assertions.catchThrowable(() -> service.register(consent, key));
        Throwable promotionFailure = Assertions.catchThrowable(() -> service.promote(provisional.promote(0, profile), 0, key));
        // Then
        Assertions.assertThat(registrationFailure).isInstanceOf(IdentityUnavailableException.class);
        Assertions.assertThat(promotionFailure).isInstanceOf(IdentityUnavailableException.class);
        Mockito.verifyNoInteractions(operations, registrationService, identityRepository, memberRepository);
    }

    @Test
    @DisplayName("昇格は所有する仮会員から同じID・コード・登録同意で作り直す")
    void promoteOwnMember() {
        // Given
        verifiedIdentity();
        freshPromotionOperation();
        linked(provisional.id());
        Mockito.when(memberRepository.findById(provisional.id())).thenReturn(Optional.of(provisional));
        Mockito.when(memberRepository.save(Mockito.any())).thenAnswer(invocation -> invocation.getArgument(0));
        Member.Full candidate = provisional.promote(0, profile);
        // When
        Member.Full result = service.promote(candidate, 0, key);
        // Then
        Assertions.assertThat(result).isEqualTo(candidate);
        Assertions.assertThat(result.id()).isEqualTo(provisional.id());
        Assertions.assertThat(result.code()).isEqualTo(provisional.code());
        Assertions.assertThat(result.registrationConsent()).isEqualTo(consent);
        Assertions.assertThat(result.version()).isEqualTo(1);
        Mockito.verify(memberRepository).save(candidate);
        Mockito.verify(identityRepository, Mockito.never()).save(Mockito.any());
    }

    @Test
    @DisplayName("他人の会員IDを指定した昇格は対象照会前に拒否する")
    void rejectOtherMember() {
        // Given
        verifiedIdentity();
        freshPromotionOperation();
        linked(UUID.randomUUID());
        Member.Full candidate = provisional.promote(0, profile);
        // When
        Throwable failure = Assertions.catchThrowable(() -> service.promote(candidate, 0, key));
        // Then
        Assertions.assertThat(failure).isInstanceOf(MemberNotFoundException.class);
        Mockito.verifyNoInteractions(memberRepository);
    }

    @Test
    @DisplayName("昇格で会員コードや登録同意を改変することはできない")
    void rejectChangedInvariants() {
        // Given
        verifiedIdentity();
        freshPromotionOperation();
        linked(provisional.id());
        Mockito.when(memberRepository.findById(provisional.id())).thenReturn(Optional.of(provisional));
        Member.Full changedCode = new Member.Full(provisional.id(), UUID.randomUUID(), 1, consent, profile);
        Member.Full changedConsent = new Member.Full(provisional.id(), provisional.code(), 1,
                new Consent("v2", Instant.EPOCH), profile);
        // When
        Throwable codeFailure = Assertions.catchThrowable(() -> service.promote(changedCode, 0, key));
        Throwable consentFailure = Assertions.catchThrowable(() -> service.promote(changedConsent, 0, key));
        // Then
        Assertions.assertThat(codeFailure).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(consentFailure).isInstanceOf(IllegalArgumentException.class);
        Mockito.verify(memberRepository, Mockito.never()).save(Mockito.any());
    }

    @Test
    @DisplayName("古い版や本会員への再昇格は保存しない")
    void rejectStaleOrAlreadyFull() {
        // Given
        verifiedIdentity();
        freshPromotionOperation();
        linked(provisional.id());
        Member.Full candidate = provisional.promote(0, profile);
        Mockito.when(memberRepository.findById(provisional.id())).thenReturn(Optional.of(provisional),
                Optional.of(candidate));
        // When
        Throwable stale = Assertions.catchThrowable(() -> service.promote(candidate, 1, key));
        Throwable alreadyFull = Assertions.catchThrowable(() -> service.promote(candidate, 1, key));
        // Then
        Assertions.assertThat(stale).isInstanceOf(MemberVersionConflictException.class);
        Assertions.assertThat(alreadyFull).isInstanceOf(MemberRegistrationConflictException.class);
        Mockito.verify(memberRepository, Mockito.never()).save(Mockito.any());
    }

    private void verifiedIdentity() {
        Mockito.when(identityProvider.current()).thenReturn(new AuthenticatedIdentityProvider.VerifiedCustomer(
                identity, new VerifiedEmail("fixture@example.test")));
    }

    private void freshProvisionalOperation() {
        Mockito.when(operations.register(Mockito.eq(identity), Mockito.eq(key), Mockito.eq(consent),
                Mockito.any())).thenAnswer(invocation -> invocation.<Supplier<Member.Provisional>>getArgument(3).get());
    }

    private void freshPromotionOperation() {
        Mockito.when(operations.promote(Mockito.eq(identity), Mockito.eq(key), Mockito.any(), Mockito.anyLong(),
                Mockito.any())).thenAnswer(invocation -> invocation.<Supplier<Member.Full>>getArgument(4).get());
    }

    private void linked(UUID memberId) {
        Mockito.when(identityRepository.findByIssuerAndSubject(identity.issuer(), identity.subject()))
                .thenReturn(Optional.of(new MemberIdentityLink(identity.issuer(), identity.subject(), memberId)));
    }
}
