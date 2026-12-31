package com.netakiryosuke.member.domain.valueobject;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class VerifiedEmailTest {
    @Test
    @DisplayName("確認済みメールを値として保持し、ログ表現に露出しない")
    void validEmail() {
        // Given
        String address = "fixture@example.test";
        // When
        VerifiedEmail email = new VerifiedEmail(address);
        // Then
        Assertions.assertThat(email.value()).isEqualTo(address);
        Assertions.assertThat(email.toString()).doesNotContain(address);
    }

    @Test
    @DisplayName("不正なメール形式は拒否する")
    void invalidEmail() {
        // Given
        String address = "not-an-email";
        // When
        Throwable failure = Assertions.catchThrowable(() -> new VerifiedEmail(address));
        // Then
        Assertions.assertThat(failure).isInstanceOf(IllegalArgumentException.class);
    }
}
