package com.netakiryosuke.member.infrastructure.repository;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
import com.netakiryosuke.member.infrastructure.dao.ConsentDao;
import com.netakiryosuke.member.infrastructure.dao.MemberDao;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class JdbcMemberRepositoryTest {
    private final MemberDao memberDao = Mockito.mock(MemberDao.class);
    private final ConsentDao consentDao = Mockito.mock(ConsentDao.class);
    private final JdbcMemberRepository memberRepository = new JdbcMemberRepository(memberDao, consentDao, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
    private final UUID id = UUID.randomUUID();
    private final UUID code = UUID.randomUUID();
    private final Consent consent = new Consent("v1", Instant.EPOCH);
    private final Profile profile = new Profile("氏名", "カナ", LocalDate.of(2000, 1, 1), "000", "住所", null);

    @Test
    @DisplayName("仮会員と同意を別のDAOから復元する")
    void provisional() {
        // Given
        Mockito.when(memberDao.selectById(id)).thenReturn(Optional.of(
                new MemberDao.MemberRow(id, code, 0, "PROVISIONAL", null, null, null, null, null, null)));
        Mockito.when(consentDao.selectByMemberId(id)).thenReturn(Optional.of(consent));
        // When
        Optional<Member> result = memberRepository.findById(id);
        // Then
        Assertions.assertThat(result).contains(new Member.Provisional(id, code, 0, consent));
    }

    @Test
    @DisplayName("会員が存在しないときは同意の照会をしない")
    void absent() {
        // Given
        Mockito.when(memberDao.selectById(id)).thenReturn(Optional.empty());
        // When
        Optional<Member> result = memberRepository.findById(id);
        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verifyNoInteractions(consentDao);
    }

    @Test
    @DisplayName("トランザクション外からの更新用照会は拒否する")
    void lockWithoutTransaction() {
        // Given
        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> memberRepository.findByIdForUpdate(id));
        Mockito.verifyNoInteractions(memberDao, consentDao);
    }

    @Test
    @DisplayName("直接本登録では会員と同意を記録しDBから復元する")
    void insert() {
        // Given
        Member.Full input = new Member.Full(id, code, 0, consent, profile);
        Mockito.when(memberDao.selectById(id)).thenReturn(Optional.of(
                new MemberDao.MemberRow(id, code, 0, "FULL", profile.name(), profile.kana(),
                        profile.birthDate(), profile.phone(), profile.address(), profile.gender())));
        Mockito.when(consentDao.selectByMemberId(id)).thenReturn(Optional.of(consent));
        // When
        Member result = memberRepository.save(input);
        // Then
        Assertions.assertThat(result).isEqualTo(input);
        Mockito.verify(memberDao).insert(input);
        Mockito.verify(consentDao).insert(id, consent);
    }

    @Test
    @DisplayName("昇格は同意の再登録を行わず保存済みの同意を返す")
    void promote() {
        // Given
        Member.Full input = new Member.Full(id, code, 1, new Consent("v2", Instant.EPOCH), profile);
        Mockito.when(memberDao.selectByIdForUpdate(id)).thenReturn(Optional.of(
                new MemberDao.MemberRow(id, code, 0, "PROVISIONAL", null, null, null, null, null, null)));
        Mockito.when(memberDao.selectById(id)).thenReturn(Optional.of(
                new MemberDao.MemberRow(id, code, 1, "FULL", profile.name(), profile.kana(),
                        profile.birthDate(), profile.phone(), profile.address(), profile.gender())));
        Mockito.when(consentDao.selectByMemberId(id)).thenReturn(Optional.of(consent));
        // When
        Member result;
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            result = memberRepository.save(input);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        // Then
        Assertions.assertThat(result).isEqualTo(new Member.Full(id, code, 1, consent, profile));
        Mockito.verify(memberDao).updatePromotion(new Member.Full(id, code, 1, consent, profile));
        Mockito.verify(consentDao, Mockito.never()).insert(Mockito.any(), Mockito.any());
    }

    @Test
    @DisplayName("保存済みプロフィールが文字数制約を満たさない場合に復元を拒否する")
    void invalidRestoration() {
        // Given
        Mockito.when(memberDao.selectById(id)).thenReturn(Optional.of(
                new MemberDao.MemberRow(id, code, 1, "FULL", "𠮷".repeat(101), profile.kana(),
                        profile.birthDate(), profile.phone(), profile.address(), profile.gender())));
        Mockito.when(consentDao.selectByMemberId(id)).thenReturn(Optional.of(consent));
        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> memberRepository.findById(id))
                .withMessage("ドメインの入力制約に違反しています");
    }

    @Test
    @DisplayName("書込みトランザクションなしの更新処理は拒否する")
    void updateWithoutTransaction() {
        // Given
        Member revised = new Member.Provisional(id, code, 1, consent);
        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> memberRepository.save(revised));
        Mockito.verifyNoInteractions(memberDao, consentDao);
    }


    @Test
    @DisplayName("退会永続化未配備では新しい退会Domainの保存をDAO呼び出し前に拒否する")
    void rejectWithdrawnSave() {
        // Given
        Member.Withdrawn withdrawn = new Member.Provisional(id, code, 1, consent).withdraw(1, Instant.EPOCH);

        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> memberRepository.save(withdrawn));
        Mockito.verifyNoInteractions(memberDao, consentDao);
    }

    @Test
    @DisplayName("退会日時を保持できない旧DB行を他の状態へ読み替えず復元を拒否する")
    void rejectWithdrawnRestorationBeforeMigration() {
        // Given
        Mockito.when(memberDao.selectById(id)).thenReturn(Optional.of(
                new MemberDao.MemberRow(id, code, 1, "WITHDRAWN", null, null, null, null, null, null)));
        Mockito.when(consentDao.selectByMemberId(id)).thenReturn(Optional.of(consent));

        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> memberRepository.findById(id));
        Mockito.verify(memberDao).selectById(id);
    }

}
