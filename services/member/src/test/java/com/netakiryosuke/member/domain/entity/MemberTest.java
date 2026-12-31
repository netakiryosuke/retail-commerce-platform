package com.netakiryosuke.member.domain.entity;

import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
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

}
