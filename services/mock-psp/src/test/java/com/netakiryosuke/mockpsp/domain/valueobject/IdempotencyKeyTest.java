package com.netakiryosuke.mockpsp.domain.valueobject;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class IdempotencyKeyTest {
    @Test
    @DisplayName("冪等キーのUnicodeコードポイント上限と下限を適用し、生値を文字列化しない")
    void validatesOpaqueKeyBounds() {
        // Given
        String supplementary = "🛍";
        // When
        IdempotencyKey key = new IdempotencyKey(supplementary.repeat(128));
        // Then
        Assertions.assertThat(key.value()).isEqualTo(supplementary.repeat(128));
        Assertions.assertThat(key.toString()).doesNotContain(supplementary);
        Assertions.assertThatThrownBy(() -> new IdempotencyKey("a".repeat(15))).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new IdempotencyKey(supplementary.repeat(129)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
