package com.netakiryosuke.productmaster.domain.entity;

import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProductCategoryTest {
    @Test
    @DisplayName("共通分類は親の自己参照を拒否し、親のないルートを許容する")
    void validatesParent() {
        // Given
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-01T00:00:00Z");

        // When・Then
        Assertions.assertThatThrownBy(() -> new ProductCategory(id, "C", "分類", id, MasterStatus.ACTIVE, 0, now))
                .isInstanceOf(IllegalArgumentException.class);
        ProductCategory root = new ProductCategory(id, "C", "分類", null, MasterStatus.ACTIVE, 0, now);
        Assertions.assertThat(root.parentId()).isNull();
    }

    @Test
    @DisplayName("共通分類の必須IDと版の境界を生成時に検証する")
    void validatesIdsAndVersions() {
        // Given
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-01T00:00:00Z");

        // When・Then
        Assertions.assertThat(new ProductCategory(id, "C", "分類", null, MasterStatus.ACTIVE, 1, now).version())
                .isEqualTo(1);
        Assertions.assertThatThrownBy(() -> new ProductCategory(id, "C", "分類", null, MasterStatus.ACTIVE, -1, now))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new ProductCategory(null, "C", "分類", null, MasterStatus.ACTIVE, 0, now))
                .isInstanceOf(ConstraintViolationException.class);
    }
}
