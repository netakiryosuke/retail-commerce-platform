package com.netakiryosuke.productmaster.presentation.validation;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CanonicalUuidTest {
    @Test
    @DisplayName("既存v4と新規v7の小文字ハイフン36字をそのまま受理する")
    void acceptsCanonicalExistingAndNewIds() {
        Assertions.assertThat(CanonicalUuid.parse("11111111-1111-4111-8111-111111111111").version()).isEqualTo(4);
        Assertions.assertThat(CanonicalUuid.parse("0195f8ab-1234-7000-8000-000000000001").version()).isEqualTo(7);
    }

    @Test
    @DisplayName("大小・省略形・空白・ハイフンなし・nullを補正せず拒否する")
    void rejectsNonCanonicalIds() {
        Assertions.assertThatThrownBy(() -> CanonicalUuid.parse("0195F8AB-1234-7000-8000-000000000001"))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> CanonicalUuid.parse("1-1-4-8-1"))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> CanonicalUuid.parse("0195f8ab123470008000000000000001"))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> CanonicalUuid.parse(" 0195f8ab-1234-7000-8000-000000000001"))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> CanonicalUuid.parse(null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
