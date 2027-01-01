package com.netakiryosuke.core.domain.valueobject;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import jakarta.validation.ConstraintViolationException;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SalesSummaryTest {
    private final SalesGroup group = new SalesGroup(SalesGrouping.MONTH, "2027-01", "2027年1月");

    @Test
    @DisplayName("純商品売上・純数量に送料を混ぜず商品返品を負数のまま反映する")
    void calculatesNetProductSalesAndQuantity() {
        // Given
        SalesSummary summary = new SalesSummary(group, 1000, -1000, 300, 30, 330, 0, 1, -1);

        // When・Then
        Assertions.assertThat(summary.saleNetAmount()).isEqualTo(1000);
        Assertions.assertThat(summary.returnNetAmount()).isEqualTo(-1000);
        Assertions.assertThat(summary.netProductSales()).isZero();
        Assertions.assertThat(summary.netQuantity()).isZero();
        Assertions.assertThat(summary.shippingNetAmount()).isEqualTo(300);
        Assertions.assertThat(summary.cardAmount()).isEqualTo(330);
    }

    @Test
    @DisplayName("返品のみの期間に純売上・数量・税額などの負数を保持する")
    void permitsNegativePeriodTotals() {
        // Given
        SalesSummary summary = new SalesSummary(group, 0, -1000, -300, -130, -1430, -100, 0, -2);

        // When・Then
        Assertions.assertThat(summary.netProductSales()).isEqualTo(-1000);
        Assertions.assertThat(summary.netQuantity()).isEqualTo(-2);
        Assertions.assertThat(summary.taxAmount()).isEqualTo(-130);
        Assertions.assertThat(summary.pointDiscountAmount()).isEqualTo(-100);
        Assertions.assertThat(summary.shippingNetAmount()).isEqualTo(-300);
    }

    @Test
    @DisplayName("安全整数の境界値を保持し範囲外・誤符号の内訳を拒否する")
    void validatesSignsAndAmountBounds() {
        // Given
        long maximum = SalesNumbers.MAX;
        SalesSummary maximumSale = new SalesSummary(group, maximum, 0, 0, 0, 0, 0, maximum, 0);
        SalesSummary maximumReturn = new SalesSummary(group, 0, -maximum, 0, 0, 0, 0, 0, -maximum);

        // When・Then
        Assertions.assertThat(maximumSale.netProductSales()).isEqualTo(maximum);
        Assertions.assertThat(maximumSale.netQuantity()).isEqualTo(maximum);
        Assertions.assertThat(maximumReturn.netProductSales()).isEqualTo(-maximum);
        Assertions.assertThat(maximumReturn.netQuantity()).isEqualTo(-maximum);
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new SalesSummary(group, maximum + 1, 0, 0, 0, 0, 0, 0, 0));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new SalesSummary(group, 0, -maximum - 1, 0, 0, 0, 0, 0, 0));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new SalesSummary(group, -1, 0, 0, 0, 0, 0, 0, 0));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new SalesSummary(group, 0, 1, 0, 0, 0, 0, 0, 0));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new SalesSummary(group, 0, 0, 0, 0, 0, 0, -1, 1));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> new SalesSummary(group, 0, 0, 0, maximum + 1, 0, 0, 0, 0));
    }
}
