package com.netakiryosuke.member.domain.valueobject;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class IdempotencyKeyTest {
    @Test
    @DisplayName("最小・最大の文字数と元の値を保持しログには出さない")
    void boundary() {
        // Given
        String minimum = "x".repeat(16);
        String maximum = "𠮷".repeat(128);
        // When
        IdempotencyKey shortKey = new IdempotencyKey(minimum);
        IdempotencyKey longKey = new IdempotencyKey(maximum);
        // Then
        Assertions.assertThat(shortKey.value()).isEqualTo(minimum);
        Assertions.assertThat(longKey.value()).isEqualTo(maximum);
        Assertions.assertThat(shortKey.toString()).doesNotContain(minimum);
    }

    @Test
    @DisplayName("短すぎる値、長すぎる値、空白・NULを拒否する")
    void invalidKeys() {
        // Given
        String tooShort = "x".repeat(15);
        String tooLong = "𠮷".repeat(129);
        String blank = " ".repeat(16);
        String nul = "x".repeat(16) + "\0";
        // When
        Throwable shortFailure = Assertions.catchThrowable(() -> new IdempotencyKey(tooShort));
        Throwable longFailure = Assertions.catchThrowable(() -> new IdempotencyKey(tooLong));
        Throwable blankFailure = Assertions.catchThrowable(() -> new IdempotencyKey(blank));
        Throwable nulFailure = Assertions.catchThrowable(() -> new IdempotencyKey(nul));
        // Then
        Assertions.assertThat(shortFailure).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(longFailure).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(blankFailure).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(nulFailure).isInstanceOf(IllegalArgumentException.class);
    }
}
