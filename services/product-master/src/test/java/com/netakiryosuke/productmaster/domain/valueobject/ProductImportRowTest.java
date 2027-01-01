package com.netakiryosuke.productmaster.domain.valueobject;

import jakarta.validation.ConstraintViolationException;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProductImportRowTest {
    @Test
    @DisplayName("型付きCSV行を直接構築しても共通文字・JAN・必須制約を保持する")
    void validatesDirectConstruction() {
        // Given
        StandardPrice price = new StandardPrice(0, StandardPriceType.EXCLUSIVE);

        // When・Then
        Assertions.assertThat(row(2, " P ", "01234565", " ", price).productCode()).isEqualTo(" P ");
        Assertions.assertThat(row(1001, "P", null, null, price).rowNumber()).isEqualTo(1001);
        Assertions.assertThatThrownBy(() -> row(1, "P", null, null, price))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> row(1002, "P", null, null, price))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> row(2, "", null, null, price))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> row(2, "P\u0080", null, null, price))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> row(2, "P", "01234566", null, price))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> row(2, "P", "123", null, price))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> row(2, "P", null, "", price))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> row(2, "P", null, null, null))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(row(2, "P", null, null, price).toString()).isEqualTo("ProductImportRow[redacted]");
    }

    private ProductImportRow row(int number, String code, String jan, String color, StandardPrice price) {
        return new ProductImportRow(number, ProductImportOperation.CREATE, code, "Name", "B", "C",
                ProductImportOperation.CREATE, "S", jan, color, null, "T", price, true, false);
    }
}
