package com.netakiryosuke.member.domain.valueobject;

import java.time.Instant;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ConsentTest {
    @Test
    @DisplayName("規約版と同意時刻が必要で販促の初期値はそれぞれ拒否")
    void defaults() {
        // Given
        // When
        Consent consent = new Consent("v1", Instant.EPOCH);
        // Then
        Assertions.assertThat(consent.newsletter()).isFalse();
        Assertions.assertThat(consent.directMail()).isFalse();
        Assertions.assertThat(consent.termsVersion()).isEqualTo("v1");
        Assertions.assertThat(consent.acceptedAt()).isEqualTo(Instant.EPOCH);
    }

    @Test
    @DisplayName("販促同意はそれぞれ独立して指定できる")
    void independentChoices() {
        // Given
        // When
        Consent newsletter = new Consent("v1", Instant.EPOCH, true, false);
        Consent directMail = new Consent("v1", Instant.EPOCH, false, true);
        // Then
        Assertions.assertThat(newsletter.newsletter()).isTrue();
        Assertions.assertThat(newsletter.directMail()).isFalse();
        Assertions.assertThat(directMail.newsletter()).isFalse();
        Assertions.assertThat(directMail.directMail()).isTrue();
    }

    @Test
    @DisplayName("同意時刻の確定は元の同意と販促選択を変えず新しい同意を生成する")
    void acceptAt() {
        // Given
        Consent original = new Consent("v2", Instant.EPOCH, true, false);
        Instant acceptedAt = Instant.EPOCH.plusSeconds(1);
        // When
        Consent accepted = original.acceptAt(acceptedAt);
        // Then
        Assertions.assertThat(accepted).isNotSameAs(original);
        Assertions.assertThat(accepted).isEqualTo(new Consent("v2", acceptedAt, true, false));
        Assertions.assertThat(original).isEqualTo(new Consent("v2", Instant.EPOCH, true, false));
    }

    @Test
    @DisplayName("規約版の空文字と同意時刻の欠落を拒否する")
    void invalid() {
        // Given
        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Consent(" ", Instant.EPOCH));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Consent("v1", null));
    }

    @Test
    @DisplayName("規約版のコードポイント境界を検証する")
    void codePointBoundaries() {
        // Given
        String termsVersion = "𠮷".repeat(64);
        // When
        Consent consent = new Consent(termsVersion, Instant.EPOCH);
        // Then
        Assertions.assertThat(consent.termsVersion()).isEqualTo(termsVersion);
        Assertions.assertThat(new Consent("𠮷".repeat(63), Instant.EPOCH).termsVersion()).isEqualTo("𠮷".repeat(63));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Consent(termsVersion + "𠮷", Instant.EPOCH));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Consent(null, Instant.EPOCH));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new Consent("　", Instant.EPOCH));
    }

}
