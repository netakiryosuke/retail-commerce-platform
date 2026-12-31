package com.netakiryosuke.productmaster.domain.entity;

import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MasterTest {
    @Test
    @DisplayName("ブランド・共通分類・税分類の必須属性とコードポイント境界、親の自己参照を検証する")
    void validatesMasterAttributes() {
        // Given
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-01T00:00:00Z");

        // When・Then
        Brand brand = new Brand(id, "B", "🛍".repeat(100), MasterStatus.ACTIVE, 0, now);
        Assertions.assertThat(brand.name()).isEqualTo("🛍".repeat(100));
        Assertions.assertThatThrownBy(() -> brand.update("🛍".repeat(101), now))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new TaxClassification(id, "", "一般品", MasterStatus.ACTIVE, 0, now))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new ProductCategory(id, "C", "分類", id, MasterStatus.ACTIVE, 0, now))
                .isInstanceOf(IllegalArgumentException.class);
        ProductCategory root = new ProductCategory(id, "C", "分類", null, MasterStatus.ACTIVE, 0, now);
        Assertions.assertThat(root.parentId()).isNull();
        Brand retired = brand.retire(now);
        Assertions.assertThat(retired.version()).isEqualTo(1);
        Assertions.assertThat(retired.retire(now)).isSameAs(retired);
        Assertions.assertThatThrownBy(() -> retired.update("新名称", now)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("ブランド・分類の必須IDと版の境界を生成時に検証する")
    void validatesIdsAndVersions() {
        // Given
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-01T00:00:00Z");

        // When・Then
        Assertions.assertThat(new Brand(id, "B", "ブランド", MasterStatus.ACTIVE, 0, now).version()).isZero();
        Assertions.assertThat(new ProductCategory(id, "C", "分類", null, MasterStatus.ACTIVE, 1, now).version())
                .isEqualTo(1);
        Assertions.assertThat(new TaxClassification(id, "T", "一般品", MasterStatus.ACTIVE, 0, now).version()).isZero();
        Assertions.assertThatThrownBy(() -> new Brand(id, "B", "ブランド", MasterStatus.ACTIVE, -1, now))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new ProductCategory(id, "C", "分類", null, MasterStatus.ACTIVE, -1, now))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new TaxClassification(id, "T", "一般品", MasterStatus.ACTIVE, -1, now))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Brand(null, "B", "ブランド", MasterStatus.ACTIVE, 0, now))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new ProductCategory(null, "C", "分類", null, MasterStatus.ACTIVE, 0, now))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new TaxClassification(null, "T", "一般品", MasterStatus.ACTIVE, 0, now))
                .isInstanceOf(ConstraintViolationException.class);
    }
}
