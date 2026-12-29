package com.netakiryosuke.member.domain.valueobject;

import java.time.LocalDate;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProfileTest {
    private final LocalDate birthDate = LocalDate.of(2000, 1, 1);

    @Test
    @DisplayName("任意の性別は未回答または空文字ならnullになる")
    void optionalGender() {
        // Given
        // When
        Profile omitted = new Profile("名", "カナ", birthDate, "000", "住所", null);
        Profile blank = new Profile("名", "カナ", birthDate, "000", "住所", " ");
        // Then
        Assertions.assertThat(omitted).isEqualTo(blank);
        Assertions.assertThat(blank.gender()).isNull();
    }

    @Test
    @DisplayName("プロフィールの文字列表現には個人情報を含めない")
    void redacted() {
        // Given
        Profile profile = new Profile("名", "カナ", birthDate, "000", "住所", "回答");
        // When
        // Then
        Assertions.assertThat(profile.toString()).isEqualTo("Profile[redacted]");
    }
}
