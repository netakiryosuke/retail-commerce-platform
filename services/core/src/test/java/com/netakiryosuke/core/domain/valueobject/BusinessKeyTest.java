package com.netakiryosuke.core.domain.valueobject;

import jakarta.validation.ConstraintViolationException;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BusinessKeyTest {
    @Test
    @DisplayName("不透明な業務キーを正規化せず完全一致で扱い、文字列表現に公開しない")
    void preservesExactBusinessKey() {
        // Given
        String key = " e\u0301 ";

        // When・Then
        Assertions.assertThat(new BusinessKey(key).value()).isEqualTo(key);
        Assertions.assertThat(new BusinessKey(key)).isNotEqualTo(new BusinessKey(" é "));
        Assertions.assertThat(new BusinessKey(key).toString()).doesNotContain(key);
    }

    @Test
    @DisplayName("業務キーのコードポイント上限とNULを検証する")
    void validatesKeyUnicode() {
        // Given
        String supplementary = "🛍".repeat(200);

        // When・Then
        Assertions.assertThat(new BusinessKey(supplementary).value()).isEqualTo(supplementary);
        Assertions.assertThatThrownBy(() -> new BusinessKey(supplementary + "a"))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new BusinessKey("\0")).isInstanceOf(ConstraintViolationException.class);
    }
}
