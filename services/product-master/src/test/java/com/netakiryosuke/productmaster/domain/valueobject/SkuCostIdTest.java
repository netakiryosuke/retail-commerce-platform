package com.netakiryosuke.productmaster.domain.valueobject;

import jakarta.validation.ConstraintViolationException;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SkuCostIdTest {
    @Test
    @DisplayName("UUIDを変更せず保持する")
    void retainsUuid() {
        // Given
        UUID value = UUID.randomUUID();

        // When
        SkuCostId id = new SkuCostId(value);

        // Then
        Assertions.assertThat(id.value()).isEqualTo(value);
        Assertions.assertThat(id).isEqualTo(new SkuCostId(value));
    }

    @Test
    @DisplayName("nullの識別子は構築時の検証で拒否する")
    void rejectsNull() {
        // Given
        UUID invalidId = null;

        // When・Then
        Assertions.assertThatThrownBy(() -> new SkuCostId(invalidId))
                .isInstanceOf(ConstraintViolationException.class);
    }
}
