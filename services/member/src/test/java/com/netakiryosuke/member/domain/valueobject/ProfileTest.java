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

    @Test
    @DisplayName("プロフィール各項目の境界はUTF-16単位でなくUnicodeコードポイントで数える")
    void codePointBoundaries() {
        // Given
        // When
        // Then
        for (int length : new int[]{100 - 1, 100}) {
            Assertions.assertThat(profileWith("name", "𠮷".repeat(length)).name())
                    .isEqualTo("𠮷".repeat(length));
        }
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> profileWith("name", "𠮷".repeat(100 + 1)))
                .withMessage("ドメインの入力制約に違反しています");
        for (int length : new int[]{100 - 1, 100}) {
            Assertions.assertThat(profileWith("kana", "𠮷".repeat(length)).kana())
                    .isEqualTo("𠮷".repeat(length));
        }
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> profileWith("kana", "𠮷".repeat(100 + 1)))
                .withMessage("ドメインの入力制約に違反しています");
        for (int length : new int[]{32 - 1, 32}) {
            Assertions.assertThat(profileWith("phone", "𠮷".repeat(length)).phone())
                    .isEqualTo("𠮷".repeat(length));
        }
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> profileWith("phone", "𠮷".repeat(32 + 1)))
                .withMessage("ドメインの入力制約に違反しています");
        for (int length : new int[]{500 - 1, 500}) {
            Assertions.assertThat(profileWith("address", "𠮷".repeat(length)).address())
                    .isEqualTo("𠮷".repeat(length));
        }
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> profileWith("address", "𠮷".repeat(500 + 1)))
                .withMessage("ドメインの入力制約に違反しています");
        for (int length : new int[]{32 - 1, 32}) {
            Assertions.assertThat(profileWith("gender", "𠮷".repeat(length)).gender())
                    .isEqualTo("𠮷".repeat(length));
        }
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> profileWith("gender", "𠮷".repeat(32 + 1)))
                .withMessage("ドメインの入力制約に違反しています");
    }

    @Test
    @DisplayName("必須項目のnullと全角空白を拒否し、任意の性別の空白はnullになる")
    void blankAndNull() {
        // Given
        // When
        // Then
        for (String field : new String[]{"name", "kana", "phone", "address"}) {
            Assertions.assertThatIllegalArgumentException().isThrownBy(() -> profileWith(field, null));
            Assertions.assertThatIllegalArgumentException().isThrownBy(() -> profileWith(field, "　"));
        }
        Assertions.assertThat(profileWith("gender", "　".repeat(33)).gender()).isNull();
    }

    private Profile profileWith(String field, String value) {
        return new Profile(field.equals("name") ? value : "名",
                field.equals("kana") ? value : "カナ", birthDate,
                field.equals("phone") ? value : "000",
                field.equals("address") ? value : "住所",
                field.equals("gender") ? value : null);
    }

}
