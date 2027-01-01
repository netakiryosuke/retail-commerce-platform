package com.netakiryosuke.productmaster.domain.entity;

import com.netakiryosuke.productmaster.domain.validation.ControlCharacterTestValues;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPrice;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPriceType;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SkuTest {
    private static final UUID PRODUCT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID TAX_CLASSIFICATION_ID = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final StandardPrice STANDARD_PRICE = new StandardPrice(1000, StandardPriceType.INCLUSIVE);

    @Test
    @DisplayName("任意の色・サイズではnullを許容し、空文字は拒否する")
    void acceptsNullButRejectsEmptyVariationValues() {
        // Given
        Sku unspecified = sku("SKU-1", null, null, null);

        // When・Then
        Assertions.assertThat(unspecified.color()).isNull();
        Assertions.assertThat(unspecified.size()).isNull();
        Assertions.assertThatThrownBy(() -> sku("SKU-1", null, "", null))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> sku("SKU-1", null, null, ""))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("JANは先頭ゼロを保持し、8桁・13桁のチェックディジットを確認する")
    void validatesJan() {
        // Given
        String jan8 = "01234565";
        String jan13 = "4006381333931";

        // When・Then
        Assertions.assertThat(sku("SKU-1", jan8, null, null).jan()).isEqualTo(jan8);
        Assertions.assertThat(sku("SKU-2", jan13, null, null).jan()).isEqualTo(jan13);
        Assertions.assertThatThrownBy(() -> sku("SKU-1", "01234566", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> sku("SKU-1", "0123456", null, null))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> sku("SKU-1", "０１２３４５６５", null, null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("SKU属性はUnicodeコードポイント長を適用し、不正なUnicodeを拒否する")
    void validatesVariationUnicode() {
        // Given
        String combining = "e\u0301".repeat(32);

        // When・Then
        Assertions.assertThat(sku("SKU-1", null, combining, null).color()).isEqualTo(combining);
        Assertions.assertThatThrownBy(() -> sku("SKU-1", null, combining + "e", null))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> sku("SKU-1", null, "", null))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> sku("SKU-1", null, "\uD800", null))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> sku("SKU-1", null, "\uDC00", null))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> sku("SKU-1", null, "\0", null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("ポイント契約上の可否は明示値を必須とする")
    void rejectsNullPointPermission() {
        // Given
        UUID skuId = UUID.randomUUID();

        // When・Then
        Assertions.assertThatThrownBy(() -> new Sku(skuId, PRODUCT_ID, "SKU-1", null, null, null,
                TAX_CLASSIFICATION_ID, STANDARD_PRICE, null, true, MasterStatus.ACTIVE, 0, NOW))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("SKUの版は0以上でなければならない")
    void validatesVersions() {
        // Given
        Sku sku = sku("SKU-1", null, null, null);

        // When・Then
        Assertions.assertThat(sku.version()).isZero();
        Sku restoredSku = new Sku(sku.id(), PRODUCT_ID, sku.code(), null, null, null,
                TAX_CLASSIFICATION_ID, STANDARD_PRICE, true, true, MasterStatus.ACTIVE, 1, NOW);
        Assertions.assertThat(restoredSku.version()).isEqualTo(1);
        Assertions.assertThatThrownBy(() -> new Sku(sku.id(), PRODUCT_ID, sku.code(), null, null, null,
                TAX_CLASSIFICATION_ID, STANDARD_PRICE, true, true, MasterStatus.ACTIVE, -1, NOW))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("SKUの必須IDを生成時に検証する")
    void rejectsNullRequiredIds() {
        // Given
        Sku sku = sku("SKU-1", null, null, null);

        // When・Then
        Assertions.assertThatThrownBy(() -> new Sku(null, PRODUCT_ID, sku.code(), null, null, null,
                TAX_CLASSIFICATION_ID, STANDARD_PRICE, true, true, MasterStatus.ACTIVE, 0, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Sku(sku.id(), null, sku.code(), null, null, null,
                TAX_CLASSIFICATION_ID, STANDARD_PRICE, true, true, MasterStatus.ACTIVE, 0, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Sku(sku.id(), PRODUCT_ID, sku.code(), null, null, null,
                null, STANDARD_PRICE, true, true, MasterStatus.ACTIVE, 0, NOW))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("SKUコードと色・サイズは新規生成・廃止済み復元の双方でCcを拒否する")
    void rejectsControlCharactersInSkuAttributes() {
        // Given
        UUID id = UUID.randomUUID();
        List<String> values = ControlCharacterTestValues.controlsAtAllPositions();

        // When・Then
        for (String value : values) {
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> sku(value, null, null, null))
                    .withMessage("Invalid domain state");
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> sku("S", null, value, null))
                    .withMessage("Invalid domain state");
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> sku("S", null, null, value))
                    .withMessage("Invalid domain state");
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> new Sku(id, PRODUCT_ID, value, null, null, null, TAX_CLASSIFICATION_ID,
                            STANDARD_PRICE, true, true, MasterStatus.RETIRED, 3, NOW))
                    .withMessage("Invalid domain state");
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> new Sku(id, PRODUCT_ID, "S", null, value, null, TAX_CLASSIFICATION_ID,
                            STANDARD_PRICE, true, true, MasterStatus.RETIRED, 3, NOW))
                    .withMessage("Invalid domain state");
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> new Sku(id, PRODUCT_ID, "S", null, null, value, TAX_CLASSIFICATION_ID,
                            STANDARD_PRICE, true, true, MasterStatus.RETIRED, 3, NOW))
                    .withMessage("Invalid domain state");
        }
    }

    @Test
    @DisplayName("SKUコードと色・サイズの有効Unicode・長さ・NULL制約を維持する")
    void preservesBusinessTextConstraints() {
        // Given
        List<String> validValues = ControlCharacterTestValues.permittedValues();
        String boundary = "𠮷".repeat(64);
        List<String> invalidValues = List.of("", "\uD800", boundary + "𠮷");

        // When・Then
        for (String value : validValues) {
            Sku existing = sku(value, null, value, value);
            Assertions.assertThat(existing.code()).isEqualTo(value);
            Assertions.assertThat(existing.color()).isEqualTo(value);
            Assertions.assertThat(existing.size()).isEqualTo(value);
        }
        Sku largest = sku(boundary, null, boundary, boundary);
        Assertions.assertThat(largest.code()).isEqualTo(boundary);
        Assertions.assertThat(largest.color()).isEqualTo(boundary);
        Assertions.assertThat(largest.size()).isEqualTo(boundary);
        for (String value : invalidValues) {
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> sku(value, null, null, null));
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> sku("S", null, value, null));
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .isThrownBy(() -> sku("S", null, null, value));
        }
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> sku(null, null, null, null));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> sku(" ", null, null, null));
        Assertions.assertThat(sku("S", null, null, null).color()).isNull();
        Assertions.assertThat(sku("S", null, null, null).size()).isNull();
        Assertions.assertThat(sku("S", null, " ", " ").color()).isEqualTo(" ");
        Assertions.assertThat(sku("S", null, " ", " ").size()).isEqualTo(" ");
    }

    @Test
    @DisplayName("JANは既存ASCII数字規則で全Ccを拒否し先頭ゼロとNULLを維持する")
    void preservesJanAsciiRule() {
        // Given
        List<String> controls = ControlCharacterTestValues.controls();

        // When・Then
        for (String control : controls) {
            for (String jan : List.of(control + "1234565", "0123" + control + "565", "0123456" + control)) {
                Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                        .isThrownBy(() -> sku("S", jan, null, null));
            }
        }
        Assertions.assertThat(sku("S", "01234565", null, null).jan()).isEqualTo("01234565");
        Assertions.assertThat(sku("S", null, null, null).jan()).isNull();
    }

    private static Sku sku(String code, String jan, String color, String size) {
        return new Sku(UUID.randomUUID(), PRODUCT_ID, code, jan, color, size, TAX_CLASSIFICATION_ID,
                STANDARD_PRICE, true, true, MasterStatus.ACTIVE, 0, NOW);
    }
}
