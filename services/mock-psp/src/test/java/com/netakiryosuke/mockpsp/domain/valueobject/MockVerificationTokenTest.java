package com.netakiryosuke.mockpsp.domain.valueobject;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MockVerificationTokenTest {
    @Test
    @DisplayName("opaque tokenのUnicodeコードポイント上限と下限を適用し、生値を文字列化しない")
    void validatesOpaqueTokenBounds() {
        // Given
        String supplementary = "🛍";
        // When
        MockVerificationToken token = new MockVerificationToken(supplementary.repeat(128));
        // Then
        Assertions.assertThat(token.value()).isEqualTo(supplementary.repeat(128));
        Assertions.assertThat(token.toString()).doesNotContain(supplementary);
        Assertions.assertThatThrownBy(() -> new MockVerificationToken("")).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new MockVerificationToken(supplementary.repeat(129)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("UnicodeのNULと孤立サロゲートを拒否する")
    void rejectsMalformedToken() {
        // Given
        String nullCharacter = "\0";
        String loneHighSurrogate = "\uD800";
        String loneLowSurrogate = "\uDC00";
        // When
        Throwable nullCharacterFailure = Assertions.catchThrowable(() -> new MockVerificationToken(nullCharacter));
        Throwable highSurrogateFailure = Assertions.catchThrowable(() -> new MockVerificationToken(loneHighSurrogate));
        Throwable lowSurrogateFailure = Assertions.catchThrowable(() -> new MockVerificationToken(loneLowSurrogate));
        // Then
        Assertions.assertThat(nullCharacterFailure).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(highSurrogateFailure).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(lowSurrogateFailure).isInstanceOf(IllegalArgumentException.class);
    }
}
