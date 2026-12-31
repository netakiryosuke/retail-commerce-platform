package com.netakiryosuke.core.domain.entity;

import com.netakiryosuke.core.domain.valueobject.CostSnapshot;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import com.netakiryosuke.core.domain.valueobject.SalesNumbers;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SaleLineTest {
    @Test
    @DisplayName("商品に原価版を必須とし送料行には原価・ポイントを許可しない")
    void validatesLineClassification() {
        // Given
        LedgerAmounts amounts = new LedgerAmounts(100, 0, 90, 10, 100);

        // When・Then
        Assertions.assertThatThrownBy(() -> new SaleLine(SalesLedgerFixture.id(1), SalesLedgerFixture.PRODUCT_LINE_ID,
                SaleLineType.PRODUCT, SalesLedgerFixture.PRODUCT, 1, amounts, 0, 0, 1000, null))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new SaleLine(SalesLedgerFixture.id(1), SalesLedgerFixture.SHIPPING_LINE_ID,
                SaleLineType.SHIPPING, null, 1, amounts, 0, 0, 1000, SalesLedgerFixture.COST))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new SaleLine(SalesLedgerFixture.id(1), SalesLedgerFixture.SHIPPING_LINE_ID,
                SaleLineType.SHIPPING, null, 1, amounts, 0, 1, 1000, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("原価の安全整数上限ちょうどを明細に保持できる")
    void acceptsMaximumCost() {
        // Given
        LedgerAmounts maximum = new LedgerAmounts(SalesNumbers.MAX, 0, SalesNumbers.MAX, 0, SalesNumbers.MAX);
        CostSnapshot maximumCost = new CostSnapshot(SalesLedgerFixture.COST_ID, 0, SalesNumbers.MAX);

        // When
        SaleLine line = new SaleLine(SalesLedgerFixture.id(1), SalesLedgerFixture.PRODUCT_LINE_ID,
                SaleLineType.PRODUCT, SalesLedgerFixture.PRODUCT, 1, maximum, 0, 0, 0, maximumCost);

        // Then
        Assertions.assertThat(line.costAmount()).isEqualTo(SalesNumbers.MAX);
    }
}
