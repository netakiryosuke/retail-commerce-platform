package com.netakiryosuke.member.application.port.contract;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class VerifiedIdentityTest {
    @Test
    @DisplayName("発行者と主体が必要")
    void invalid() {
        // Given
        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new VerifiedIdentity("", "subject"));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new VerifiedIdentity("issuer", " "));
    }

    @Test
    @DisplayName("文字列表現は認証主体を公開しない")
    void redacted() {
        // Given
        VerifiedIdentity identity = new VerifiedIdentity("issuer", "subject");
        // When
        // Then
        Assertions.assertThat(identity.toString()).isEqualTo("VerifiedIdentity[redacted]");
    }
}
