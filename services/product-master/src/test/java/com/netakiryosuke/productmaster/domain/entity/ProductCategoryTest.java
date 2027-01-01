package com.netakiryosuke.productmaster.domain.entity;

import com.netakiryosuke.productmaster.domain.validation.ControlCharacterTestValues;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.List;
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

    @Test
    @DisplayName("共通分類コードと名称は新規生成・廃止済み復元の双方でCcを拒否する")
    void rejectsControlCharactersInCodeAndName() {
        // Given
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-01T00:00:00Z");
        List<String> values = ControlCharacterTestValues.controlsAtAllPositions();

        // When・Then
        for (String value : values) {
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> new ProductCategory(id, value, "名称", null, MasterStatus.ACTIVE, 0, now))
                    .withMessage("Invalid domain state");
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> new ProductCategory(id, "C", value, null, MasterStatus.ACTIVE, 0, now))
                    .withMessage("Invalid domain state");
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> new ProductCategory(id, value, "名称", null, MasterStatus.RETIRED, 3, now))
                    .withMessage("Invalid domain state");
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> new ProductCategory(id, "C", value, null, MasterStatus.RETIRED, 3, now))
                    .withMessage("Invalid domain state");
        }
    }

    @Test
    @DisplayName("共通分類コードと名称の有効なUnicode・長さ・必須制約を維持する")
    void preservesBusinessTextConstraints() {
        // Given
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-01T00:00:00Z");
        String codeBoundary = "𠮷".repeat(64);
        String nameBoundary = "𠮷".repeat(100);
        List<String> validValues = ControlCharacterTestValues.permittedValues();
        List<String> invalidValues = List.of("", " ", "\uD800");

        // When・Then
        for (String value : validValues) {
            ProductCategory existing = new ProductCategory(id, value, value, null, MasterStatus.ACTIVE, 0, now);
            Assertions.assertThat(existing.code()).isEqualTo(value);
            Assertions.assertThat(existing.name()).isEqualTo(value);
        }
        ProductCategory boundary = new ProductCategory(id, codeBoundary, nameBoundary, null, MasterStatus.ACTIVE, 0, now);
        Assertions.assertThat(boundary.code()).isEqualTo(codeBoundary);
        Assertions.assertThat(boundary.name()).isEqualTo(nameBoundary);
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new ProductCategory(id, codeBoundary + "𠮷", nameBoundary, null, MasterStatus.ACTIVE, 0, now));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new ProductCategory(id, codeBoundary, nameBoundary + "𠮷", null, MasterStatus.ACTIVE, 0, now));
        for (String value : invalidValues) {
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> new ProductCategory(id, value, "名称", null, MasterStatus.ACTIVE, 0, now));
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> new ProductCategory(id, "C", value, null, MasterStatus.ACTIVE, 0, now));
        }
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new ProductCategory(id, null, "名称", null, MasterStatus.ACTIVE, 0, now));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new ProductCategory(id, "C", null, null, MasterStatus.ACTIVE, 0, now));
    }

    @Test
    @DisplayName("共通分類名称のCcを更新時にも拒否し既存名称・版を保持する")
    void rejectsControlCharactersInNameUpdate() {
        // Given
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-01T00:00:00Z");
        ProductCategory existing = new ProductCategory(id, "C", "名称", null, MasterStatus.ACTIVE, 3, now);

        // When・Then
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> existing.update("名称\t", null, now));
        Assertions.assertThat(existing.name()).isEqualTo("名称");
        Assertions.assertThat(existing.version()).isEqualTo(3);
    }
}
