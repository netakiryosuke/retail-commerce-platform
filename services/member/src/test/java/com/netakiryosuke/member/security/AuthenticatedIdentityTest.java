package com.netakiryosuke.member.security;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AuthenticatedIdentityTest {
    @Test
    @DisplayName("発行者と主体が必要")
    void invalid() {
        // Given
        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new AuthenticatedIdentity("", "subject"));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new AuthenticatedIdentity("issuer", " "));
    }

    @Test
    @DisplayName("文字列表現は認証主体を公開しない")
    void redacted() {
        // Given
        AuthenticatedIdentity identity = new AuthenticatedIdentity("issuer", "subject");
        // When
        // Then
        Assertions.assertThat(identity.toString()).isEqualTo("AuthenticatedIdentity[redacted]");
    }
}
