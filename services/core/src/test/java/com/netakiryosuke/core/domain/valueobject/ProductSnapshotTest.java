package com.netakiryosuke.core.domain.valueobject;

import jakarta.validation.ConstraintViolationException;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProductSnapshotTest {
    @Test
    @DisplayName("商品名のUnicodeコードポイント上限と不正サロゲートを検証する")
    void validatesProductNameUnicode() {
        // Given
        UUID skuId = UUID.fromString("66666666-6666-4666-8666-666666666666");
        UUID categoryId = UUID.fromString("77777777-7777-4777-8777-777777777777");
        String supplementary = "🛍".repeat(200);

        // When・Then
        Assertions.assertThat(new ProductSnapshot(skuId, categoryId, supplementary, "分類").skuName()).isEqualTo(supplementary);
        Assertions.assertThatThrownBy(() -> new ProductSnapshot(skuId, categoryId, "\uD800", "分類"))
                .isInstanceOf(ConstraintViolationException.class);
    }
}
