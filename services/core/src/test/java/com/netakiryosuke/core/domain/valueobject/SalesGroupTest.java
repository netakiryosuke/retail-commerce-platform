package com.netakiryosuke.core.domain.valueobject;

import jakarta.validation.ConstraintViolationException;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SalesGroupTest {
    @Test
    @DisplayName("SKUと共通分類のキーは既存UUIDの標準表記を保持する")
    void preservesCanonicalIdentifiers() {
        // Given
        String key = "a1111111-1111-4111-8111-111111111111";

        // When
        SalesGroup sku = new SalesGroup(SalesGrouping.SKU, key, "商品");
        SalesGroup category = new SalesGroup(SalesGrouping.CATEGORY, key, "分類");

        // Then
        Assertions.assertThat(sku.key()).isEqualTo(key);
        Assertions.assertThat(category.key()).isEqualTo(key);
        Assertions.assertThat(sku.groupBy()).isEqualTo(SalesGrouping.SKU);
        Assertions.assertThat(category.groupBy()).isEqualTo(SalesGrouping.CATEGORY);
    }

    @Test
    @DisplayName("SKU・共通分類の不正なUUIDキーを拒否する")
    void rejectsInvalidIdentifiers() {
        // Given
        String uppercase = "A1111111-1111-4111-8111-111111111111";
        String shortened = "1-1-1-1-1";

        // When・Then
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new SalesGroup(SalesGrouping.SKU, uppercase, "商品"));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new SalesGroup(SalesGrouping.CATEGORY, shortened, "分類"));
    }

    @Test
    @DisplayName("キーとラベルの文字数境界をUnicodeコードポイントで検証する")
    void validatesTextBounds() {
        // Given
        String overlongKey = "𠮷".repeat(101);
        String key = "2027-01-01";
        String label = "𠮷".repeat(200);

        // When・Then
        Assertions.assertThat(new SalesGroup(SalesGrouping.DAY, key, label).label()).isEqualTo(label);
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new SalesGroup(SalesGrouping.MONTH, overlongKey, label));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new SalesGroup(SalesGrouping.DAY, key, label + "字"));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new SalesGroup(SalesGrouping.DAY, "", label));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new SalesGroup(SalesGrouping.DAY, key, null));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new SalesGroup(null, key, label));
    }
}
