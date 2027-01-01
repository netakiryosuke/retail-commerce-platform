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

class TaxClassificationTest {
    @Test
    @DisplayName("税分類の空コードを生成時に拒否する")
    void rejectsBlankCode() {
        // Given
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-01T00:00:00Z");

        // When・Then
        Assertions.assertThatThrownBy(() -> new TaxClassification(id, "", "一般品", MasterStatus.ACTIVE, 0, now))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("税分類の必須IDと版の境界を生成時に検証する")
    void validatesIdsAndVersions() {
        // Given
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-01T00:00:00Z");

        // When・Then
        Assertions.assertThat(new TaxClassification(id, "T", "一般品", MasterStatus.ACTIVE, 0, now).version()).isZero();
        Assertions.assertThatThrownBy(() -> new TaxClassification(id, "T", "一般品", MasterStatus.ACTIVE, -1, now))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new TaxClassification(null, "T", "一般品", MasterStatus.ACTIVE, 0, now))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("税分類コードと名称は新規生成・廃止済み復元の双方でCcを拒否する")
    void rejectsControlCharactersInCodeAndName() {
        // Given
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-01T00:00:00Z");
        List<String> values = ControlCharacterTestValues.controlsAtAllPositions();

        // When・Then
        for (String value : values) {
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> new TaxClassification(id, value, "名称", MasterStatus.ACTIVE, 0, now))
                    .withMessage("Invalid domain state");
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> new TaxClassification(id, "C", value, MasterStatus.ACTIVE, 0, now))
                    .withMessage("Invalid domain state");
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> new TaxClassification(id, value, "名称", MasterStatus.RETIRED, 3, now))
                    .withMessage("Invalid domain state");
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> new TaxClassification(id, "C", value, MasterStatus.RETIRED, 3, now))
                    .withMessage("Invalid domain state");
        }
    }

    @Test
    @DisplayName("税分類コードと名称の有効なUnicode・長さ・必須制約を維持する")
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
            TaxClassification existing = new TaxClassification(id, value, value, MasterStatus.ACTIVE, 0, now);
            Assertions.assertThat(existing.code()).isEqualTo(value);
            Assertions.assertThat(existing.name()).isEqualTo(value);
        }
        TaxClassification boundary = new TaxClassification(id, codeBoundary, nameBoundary, MasterStatus.ACTIVE, 0, now);
        Assertions.assertThat(boundary.code()).isEqualTo(codeBoundary);
        Assertions.assertThat(boundary.name()).isEqualTo(nameBoundary);
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new TaxClassification(id, codeBoundary + "𠮷", nameBoundary, MasterStatus.ACTIVE, 0, now));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new TaxClassification(id, codeBoundary, nameBoundary + "𠮷", MasterStatus.ACTIVE, 0, now));
        for (String value : invalidValues) {
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> new TaxClassification(id, value, "名称", MasterStatus.ACTIVE, 0, now));
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> new TaxClassification(id, "C", value, MasterStatus.ACTIVE, 0, now));
        }
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new TaxClassification(id, null, "名称", MasterStatus.ACTIVE, 0, now));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new TaxClassification(id, "C", null, MasterStatus.ACTIVE, 0, now));
    }

    @Test
    @DisplayName("税分類名称のCcを更新時にも拒否し既存名称・版を保持する")
    void rejectsControlCharactersInNameUpdate() {
        // Given
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-01T00:00:00Z");
        TaxClassification existing = new TaxClassification(id, "C", "名称", MasterStatus.ACTIVE, 3, now);

        // When・Then
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> existing.update("名称\t", now));
        Assertions.assertThat(existing.name()).isEqualTo("名称");
        Assertions.assertThat(existing.version()).isEqualTo(3);
    }
}
