package com.netakiryosuke.ec.domain.valueobject;

import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EcImageLinkTest {

    @Test
    @DisplayName("画像識別子とゼロ起点保存位置を整数境界まで保持する")
    void retainsLink() {
        // Given
        UUID imageId = UUID.randomUUID();

        // When
        EcImageLink first = new EcImageLink(imageId, 0);
        EcImageLink last = new EcImageLink(imageId, Integer.MAX_VALUE);

        // Then
        Assertions.assertThat(first.imageId()).isEqualTo(imageId);
        Assertions.assertThat(first.position()).isZero();
        Assertions.assertThat(last.position()).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    @DisplayName("画像ID欠損と負の保存位置を拒否する")
    void rejectsInvalidLink() {
        // Given
        UUID imageId = UUID.randomUUID();

        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new EcImageLink(null, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new EcImageLink(imageId, -1));
    }
}
