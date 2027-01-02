package com.netakiryosuke.member.domain.entity;

import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MemberTest {
    private final LocalDate birthDate = LocalDate.of(2000, 1, 1);
    private final Profile profile = new Profile("氏名", "カナ", birthDate, "000", "住所", null);
    private final Consent registrationConsent = new Consent("v1", Instant.EPOCH);
    private final Member.Provisional provisional =
            new Member.Provisional(UUID.randomUUID(), UUID.randomUUID(), 0, registrationConsent);

    @Test
    @DisplayName("仮会員は住所不要で販促は初期拒否、昇格時に識別子とコードを維持する")
    void promotion() {
        // Given
        Consent consent = new Consent("v1", Instant.EPOCH);
        // When
        Member.Full full = provisional.promote(0, profile);
        // Then
        Assertions.assertThat(consent.newsletter()).isFalse();
        Assertions.assertThat(consent.directMail()).isFalse();
        Assertions.assertThat(full.id()).isEqualTo(provisional.id());
        Assertions.assertThat(full.code()).isEqualTo(provisional.code());
        Assertions.assertThat(full.version()).isEqualTo(1);
    }

    @Test
    @DisplayName("古い版と再昇格を拒否し、本会員の編集でも降格できない")
    void transitions() {
        // Given
        Member.Full full = provisional.promote(0, profile);
        // When
        Member revised = full.revise(profile);
        // Then
        Assertions.assertThat(revised).isInstanceOf(Member.Full.class);
        Assertions.assertThatIllegalStateException().isThrownBy(() -> provisional.promote(1, profile));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> full.promote(1, profile));
    }

    @Test
    @DisplayName("直接本登録でも性別を削除できるが生年月日は変更できない")
    void birthDate() {
        // Given
        Member.Full full = new Member.Full(UUID.randomUUID(), UUID.randomUUID(), 0, registrationConsent,
                new Profile("氏名", "カナ", birthDate, "000", "住所", "回答あり"));
        // When
        Member.Full revised = full.revise(profile);
        // Then
        Assertions.assertThat(revised.profile().gender()).isNull();
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                full.revise(new Profile("氏名", "カナ", birthDate.plusDays(1), "000", "住所", null)));
    }

    @Test
    @DisplayName("本登録と昇格で必須項目の欠落を拒否する")
    void requiredFields() {
        // Given
        UUID id = provisional.id();
        // When
        UUID code = provisional.code();
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Member.Full(id, code, 0, registrationConsent, null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> provisional.promote(0, null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Consent(" ", Instant.EPOCH));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Profile("", "カナ", birthDate, "0", "住所", null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Profile("名", " ", birthDate, "0", "住所", null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Profile("名", "カナ", null, "0", "住所", null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Profile("名", "カナ", birthDate, "", "住所", null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Profile("名", "カナ", birthDate, "0", " ", null));
    }

    @Test
    @DisplayName("会員の直接生成と復元で識別子の相違、非負版、同意の必須条件を保持する")
    void restoreInvariants() {
        // Given
        UUID id = provisional.id();
        UUID code = provisional.code();
        // When
        Member restored = new Member.Full(id, code, 4, registrationConsent, profile);
        // Then
        Assertions.assertThat(restored.version()).isEqualTo(4);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Member.Provisional(id, id, 0, registrationConsent));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Member.Provisional(id, code, -1, registrationConsent));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Member.Provisional(null, code, 0, registrationConsent));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Member.Provisional(id, code, 0, null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Member.Full(id, id, 0, registrationConsent, profile));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Member.Full(id, code, -1, registrationConsent, profile));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Member.Full(id, code, 0, null, profile));
    }

    @Test
    @DisplayName("本会員は初回同意と不変属性を維持しながらプロフィールと販促同意を同時更新できる")
    void reviseFullMember() {
        // Given
        Member.Full current = new Member.Full(provisional.id(), provisional.code(), 3,
                new Consent("v1", Instant.EPOCH, true, false), profile);
        Profile changedProfile = new Profile("変更氏名", "カナ", birthDate, "001", "別住所", " ");
        Member.Full candidate = new Member.Full(current.id(), current.code(), 3,
                new Consent("v1", Instant.EPOCH, false, true), changedProfile);

        // When
        Member revised = current.revise(candidate, 3);

        // Then
        Assertions.assertThat(revised).isEqualTo(new Member.Full(current.id(), current.code(), 4,
                new Consent("v1", Instant.EPOCH, false, true), changedProfile));
        Assertions.assertThat(((Member.Full) revised).profile().gender()).isNull();
        Assertions.assertThat(current.registrationConsent().newsletter()).isTrue();
    }

    @Test
    @DisplayName("仮会員の販促同意だけを変更でき、昇格後も同意を維持する")
    void reviseProvisionalMember() {
        // Given
        Member candidate = new Member.Provisional(provisional.id(), provisional.code(), 0,
                new Consent("v1", Instant.EPOCH, true, true));

        // When
        Member revised = provisional.revise(candidate, 0);

        // Then
        Assertions.assertThat(revised).isEqualTo(new Member.Provisional(provisional.id(), provisional.code(), 1,
                candidate.registrationConsent()));
        Assertions.assertThat(revised.promote(1, profile).registrationConsent())
                .isEqualTo(candidate.registrationConsent());
    }

    @Test
    @DisplayName("プロフィール更新では現在版と候補版の双方および不変属性を照合する")
    void rejectStaleOrImmutableChanges() {
        // Given
        Member.Full current = new Member.Full(provisional.id(), provisional.code(), 2, registrationConsent, profile);
        // When・Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> current.revise(current, 1));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> current.revise(
                new Member.Full(current.id(), current.code(), 1, registrationConsent, profile), 2));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> current.revise(
                new Member.Full(UUID.randomUUID(), current.code(), 2, registrationConsent, profile), 2));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> current.revise(
                new Member.Full(current.id(), UUID.randomUUID(), 2, registrationConsent, profile), 2));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> current.revise(
                new Member.Provisional(current.id(), current.code(), 2, registrationConsent), 2));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> provisional.revise(
                new Member.Full(provisional.id(), provisional.code(), 0, registrationConsent, profile), 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> current.revise(
                new Member.Full(current.id(), current.code(), 2, new Consent("v2", Instant.EPOCH), profile), 2));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> current.revise(
                new Member.Full(current.id(), current.code(), 2, new Consent("v1", Instant.EPOCH.plusSeconds(1)), profile), 2));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> current.revise(
                new Member.Full(current.id(), current.code(), 2, registrationConsent,
                        new Profile("氏名", "カナ", birthDate.plusDays(1), "000", "住所", null)), 2));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> current.revise(null, 2));
    }

    @Test
    @DisplayName("会員版が上限の場合は更新で版を巻き戻さない")
    void rejectOverflow() {
        // Given
        Member current = new Member.Provisional(provisional.id(), provisional.code(), Long.MAX_VALUE, registrationConsent);
        // When・Then
        Assertions.assertThatThrownBy(() -> current.revise(current, Long.MAX_VALUE))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    @DisplayName("本会員の退会はプロフィールを保持せず会員ID・内部コード・初回同意を残し販促を停止する")
    void withdrawFullMember() {
        // Given
        Consent marketing = new Consent("v1", Instant.EPOCH, true, true);
        Member.Full full = new Member.Full(provisional.id(), provisional.code(), 3, marketing, profile);
        Instant withdrawnAt = Instant.EPOCH.plusSeconds(1);

        // When
        Member.Withdrawn withdrawn = full.withdraw(3, withdrawnAt);

        // Then
        Assertions.assertThat(withdrawn).isEqualTo(new Member.Withdrawn(full.id(), full.code(), 4,
                registrationConsent, withdrawnAt));
        Assertions.assertThat(withdrawn.registrationConsent().newsletter()).isFalse();
        Assertions.assertThat(withdrawn.registrationConsent().directMail()).isFalse();
        Assertions.assertThat(withdrawn.getClass().getRecordComponents())
                .extracting(RecordComponent::getName)
                .containsExactly("id", "code", "version", "registrationConsent", "withdrawnAt");
        Assertions.assertThat(withdrawn.toString()).doesNotContain(full.id().toString(), full.code().toString(),
                profile.name(), profile.kana(), profile.address(), profile.phone());
        Assertions.assertThat(full.profile()).isEqualTo(profile);
    }

    @Test
    @DisplayName("仮会員の退会と退会済みの再昇格・編集・再退会を区別する")
    void withdrawProvisionalMember() {
        // Given
        Member.Withdrawn withdrawn = provisional.withdraw(0, Instant.EPOCH);

        // When
        // Then
        Assertions.assertThat(withdrawn.version()).isEqualTo(1);
        Assertions.assertThatIllegalStateException().isThrownBy(() -> provisional.withdraw(1, Instant.EPOCH));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> withdrawn.promote(1, profile));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> withdrawn.revise(withdrawn, 1));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> withdrawn.revise(provisional, 1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Member.Provisional(provisional.id(), provisional.code(), 1, registrationConsent)
                        .revise(withdrawn, 1));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> withdrawn.withdraw(1, Instant.EPOCH));
    }

    @Test
    @DisplayName("退会済みの直接構築も状態・日時・販促同意の不変条件を満たす必要がある")
    void validateRestoredWithdrawnMember() {
        // Given
        UUID id = provisional.id();
        UUID code = provisional.code();
        Instant withdrawnAt = Instant.EPOCH.plusSeconds(1);
        Consent granted = new Consent("v1", Instant.EPOCH, false, true);

        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new Member.Withdrawn(id, code, 4, granted, withdrawnAt));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new Member.Withdrawn(id, code, 0, registrationConsent, withdrawnAt));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new Member.Withdrawn(id, id, 4, registrationConsent, withdrawnAt));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new Member.Withdrawn(id, code, 4, null, withdrawnAt));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new Member.Withdrawn(id, code, 4, registrationConsent, null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new Member.Withdrawn(id, code, 4, registrationConsent, Instant.EPOCH.minusSeconds(1)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new Member.Withdrawn(id, code, 4, registrationConsent, withdrawnAt.plusNanos(1)));
        Assertions.assertThatThrownBy(() -> new Member.Provisional(id, code, Long.MAX_VALUE, registrationConsent)
                .withdraw(Long.MAX_VALUE, withdrawnAt)).isInstanceOf(ArithmeticException.class);
    }

}
