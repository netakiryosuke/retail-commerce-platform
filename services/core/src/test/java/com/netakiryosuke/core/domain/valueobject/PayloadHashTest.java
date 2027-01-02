package com.netakiryosuke.core.domain.valueobject;

import jakarta.validation.ConstraintViolationException;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PayloadHashTest {
    @Test
    @DisplayName("固定32バイトを保持し、構築時と参照時の配列変更で値が変化しない")
    void preservesDigestValue() {
        // Given
        byte[] bytes = new byte[32];
        PayloadHash digest = new PayloadHash(bytes);
        // When
        bytes[0] = 1;
        digest.value()[1] = 2;
        // Then
        Assertions.assertThat(digest.value()).containsExactly(new byte[32]);
        Assertions.assertThat(digest).isEqualTo(new PayloadHash(new byte[32]));
        Assertions.assertThat(digest.hashCode()).isEqualTo(new PayloadHash(new byte[32]).hashCode());
    }

    @Test
    @DisplayName("SHA-256の幅と異なる値、または未設定を拒否する")
    void rejectsInvalidLength() {
        // Given
        // When・Then
        Assertions.assertThatThrownBy(() -> new PayloadHash(null)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new PayloadHash(new byte[31])).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new PayloadHash(new byte[33])).isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("異なるダイジェストは同値でなく文字列表現に値を出さない")
    void distinguishesDigestWithoutDisclosure() {
        // Given
        byte[] other = new byte[32];
        other[0] = 1;
        // When
        PayloadHash digest = new PayloadHash(other);
        // Then
        Assertions.assertThat(digest).isNotEqualTo(new PayloadHash(new byte[32]));
        Assertions.assertThat(digest.toString()).isEqualTo("PayloadHash[redacted]");
    }
}
