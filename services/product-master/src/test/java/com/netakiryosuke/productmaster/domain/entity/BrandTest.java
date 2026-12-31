package com.netakiryosuke.productmaster.domain.entity;

import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BrandTest {
    @Test
    @DisplayName("ブランド名のコードポイント境界と廃止後の更新禁止を検証する")
    void validatesNameAndRetirement() {
        // Given
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-01T00:00:00Z");

        // When・Then
        Brand brand = new Brand(id, "B", "🛍".repeat(100), MasterStatus.ACTIVE, 0, now);
        Assertions.assertThat(brand.name()).isEqualTo("🛍".repeat(100));
        Assertions.assertThatThrownBy(() -> brand.update("🛍".repeat(101), now))
                .isInstanceOf(ConstraintViolationException.class);
        Brand retired = brand.retire(now);
        Assertions.assertThat(retired.version()).isEqualTo(1);
        Assertions.assertThat(retired.retire(now)).isSameAs(retired);
        Assertions.assertThatThrownBy(() -> retired.update("新名称", now)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("ブランドの必須IDと版の境界を生成時に検証する")
    void validatesIdsAndVersions() {
        // Given
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-01T00:00:00Z");

        // When・Then
        Assertions.assertThat(new Brand(id, "B", "ブランド", MasterStatus.ACTIVE, 0, now).version()).isZero();
        Assertions.assertThatThrownBy(() -> new Brand(id, "B", "ブランド", MasterStatus.ACTIVE, -1, now))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Brand(null, "B", "ブランド", MasterStatus.ACTIVE, 0, now))
                .isInstanceOf(ConstraintViolationException.class);
    }
}
