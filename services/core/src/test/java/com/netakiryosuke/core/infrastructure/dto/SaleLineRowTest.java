package com.netakiryosuke.core.infrastructure.dto;

import com.netakiryosuke.core.domain.entity.SaleLine;
import com.netakiryosuke.core.domain.valueobject.CostSnapshot;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SaleLineRowTest {
    @Test
    @DisplayName("商品行は商品属性と固定原価を復元する")
    void restoresProductLine() {
        // Given
        UUID id = UUID.randomUUID();
        UUID sourceLineId = UUID.randomUUID();
        UUID skuId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        UUID costId = UUID.randomUUID();
        SaleLineRow row = new SaleLineRow(id, sourceLineId, "PRODUCT", skuId, categoryId,
                "分類", "試験商品", 2, 2200, 1, 1999, 200, 2199, 1, 3, 1000, 600, costId, 7L);

        // When
        SaleLine result = row.toDomain();

        // Then
        Assertions.assertThat(result).isEqualTo(new SaleLine(id, sourceLineId, SaleLineType.PRODUCT,
                new ProductSnapshot(skuId, categoryId, "試験商品", "分類"), 2,
                new LedgerAmounts(2200, 1, 1999, 200, 2199), 1, 3, 1000,
                new CostSnapshot(costId, 7, 600)));
    }

    @Test
    @DisplayName("送料行は商品属性と原価版なしで復元する")
    void restoresShippingLine() {
        // Given
        UUID id = UUID.randomUUID();
        UUID sourceLineId = UUID.randomUUID();
        SaleLineRow row = new SaleLineRow(id, sourceLineId, "SHIPPING", null, null,
                null, null, 1, 550, 0, 500, 50, 550, 0, 0, 1000, 0, null, null);

        // When
        SaleLine result = row.toDomain();

        // Then
        Assertions.assertThat(result).isEqualTo(new SaleLine(id, sourceLineId, SaleLineType.SHIPPING,
                null, 1, new LedgerAmounts(550, 0, 500, 50, 550), 0, 0, 1000, null));
    }
}
