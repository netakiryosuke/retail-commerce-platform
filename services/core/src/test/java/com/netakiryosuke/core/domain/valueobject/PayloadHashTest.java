package com.netakiryosuke.core.domain.valueobject;

import jakarta.validation.ConstraintViolationException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.Map;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PayloadHashTest {
    @Test
    @DisplayName("全6共通正例の元バイト列から固定SHA-256を生成しUTF-8文字を保持する")
    void hashesOriginalSharedFixtureBytes() throws Exception {
        // Given
        Map<String, String> expected = Map.of(
                "order-accepted", "cb6da0060496656e1fea06892d855eb319594cc0e92769c5e04d91440740dbb2",
                "order-accepted-zero-points", "b920a8e7adc74f6f410b15ab9c76200846f530c80fd64524fd0b6777a55a3eaa",
                "order-cancelled", "8ac9f050ace61d2bde77b5f79262306362b3de1c142d44f928cfe52e09a96078",
                "order-shipped", "5e85ea4ca8cecf52cfc99b27fc9b46c862de22791d93bd8e9a467ae1c8fa4185",
                "order-shipped-zero-points", "0058dc8f6c55efa0941f1db1f85170c06ad6dbff10b1661b464ce179d92d9b10",
                "return-refunded", "51de8b8f497965a96a87216acf643ccc54e0ac9216b0b597c24b0ca9e2e6a8c6");
        // When・Then
        for (Map.Entry<String, String> fixture : expected.entrySet()) {
            byte[] wireBytes = Files.readAllBytes(Path.of("../../docs/events/fixtures", fixture.getKey() + ".json"));
            PayloadHash actual = PayloadHash.fromValidatedWireBytes(wireBytes);
            wireBytes[0] = 0;
            Assertions.assertThat(actual.value()).containsExactly(HexFormat.of().parseHex(fixture.getValue()));
        }
    }

    @Test
    @DisplayName("未設定と空のwire値はダイジェスト生成対象にしない")
    void rejectsAbsentWireValue() {
        // Given
        // When・Then
        Assertions.assertThatThrownBy(() -> PayloadHash.fromValidatedWireBytes(null))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> PayloadHash.fromValidatedWireBytes(new byte[0]))
                .isInstanceOf(IllegalArgumentException.class);
    }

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
