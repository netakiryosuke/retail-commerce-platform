package com.netakiryosuke.mockpsp.domain.valueobject;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OperationDigestTest {
    @Test
    @DisplayName("不正な内部ダイジェストの大文字と短い長さを拒否する")
    void rejectsMalformedDigest() {
        // Given
        String uppercaseDigest = "A".repeat(64);
        String shortDigest = "a".repeat(63);
        // When
        Throwable uppercaseDigestFailure = Assertions.catchThrowable(() -> new OperationDigest(uppercaseDigest));
        Throwable shortDigestFailure = Assertions.catchThrowable(() -> new OperationDigest(shortDigest));
        // Then
        Assertions.assertThat(uppercaseDigestFailure).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(shortDigestFailure).isInstanceOf(IllegalArgumentException.class);
    }
}
