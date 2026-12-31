package com.netakiryosuke.core.domain.entity;

import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import jakarta.validation.ConstraintViolationException;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReturnLineTest {
    @Test
    @DisplayName("返品数量は負数とし送料行の再販可能数量を拒否する")
    void rejectsInvalidReturnLine() {
        // Given
        LedgerAmounts amounts = new LedgerAmounts(100, 0, 90, 10, 100);

        // When・Then
        Assertions.assertThatThrownBy(() -> new ReturnLine(SalesLedgerFixture.id(10), SalesLedgerFixture.id(1),
                SalesLedgerFixture.SHIPPING_LINE_ID, SaleLineType.SHIPPING, 1, 0, amounts.reverse(),
                0, 0, 0, 1000, 0)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new ReturnLine(SalesLedgerFixture.id(10), SalesLedgerFixture.id(1),
                SalesLedgerFixture.SHIPPING_LINE_ID, SaleLineType.SHIPPING, -1, 1, amounts.reverse(),
                0, 0, 0, 1000, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
