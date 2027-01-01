package com.netakiryosuke.ec.domain.valueobject;

import java.nio.charset.StandardCharsets;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DocumentContentFingerprintTest {
    private static final String SHA256_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Test
    @DisplayName("実バイト列のSHA-256とバイト数を固定して同一値として復元する")
    void fingerprintsDocumentBytes() {
        // Given
        byte[] content = "abc".getBytes(StandardCharsets.US_ASCII);

        // When
        DocumentContentFingerprint fingerprint = DocumentContentFingerprint.fromBytes(content);

        // Then
        Assertions.assertThat(fingerprint.sha256()).isEqualTo(SHA256_ABC);
        Assertions.assertThat(fingerprint.byteSize()).isEqualTo(3);
        Assertions.assertThat(fingerprint).isEqualTo(new DocumentContentFingerprint(SHA256_ABC, 3));
    }

    @Test
    @DisplayName("同一原本の再取得は一致し同サイズ改変・異サイズ・欠損を拒否する")
    void detectsAlteredOrMissingBytes() {
        // Given
        DocumentContentFingerprint fingerprint = new DocumentContentFingerprint(SHA256_ABC, 3);
        byte[] actual = "abc".getBytes(StandardCharsets.US_ASCII);

        // When・Then
        Assertions.assertThat(fingerprint.matches(actual)).isTrue();
        actual[0] = 'x';
        Assertions.assertThat(fingerprint.matches(actual)).isFalse();
        Assertions.assertThat(fingerprint.matches("abcd".getBytes(StandardCharsets.US_ASCII))).isFalse();
        Assertions.assertThat(fingerprint.matches(new byte[0])).isFalse();
        Assertions.assertThat(fingerprint.matches(null)).isFalse();
    }

    @Test
    @DisplayName("原本の欠損から新しい正当な指紋を生成しない")
    void rejectsMissingContent() {
        // Given
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> DocumentContentFingerprint.fromBytes(null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> DocumentContentFingerprint.fromBytes(new byte[0]));
    }

    @Test
    @DisplayName("復元時もSHA256の正規形式と正のバイト数を必須とする")
    void validatesRehydratedFingerprint() {
        // Given
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new DocumentContentFingerprint(null, 3));
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> new DocumentContentFingerprint("a".repeat(63), 3));
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> new DocumentContentFingerprint("a".repeat(65), 3));
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> new DocumentContentFingerprint("A".repeat(64), 3));
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> new DocumentContentFingerprint("g".repeat(64), 3));
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> new DocumentContentFingerprint(SHA256_ABC, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> new DocumentContentFingerprint(SHA256_ABC, -1));
    }
}
