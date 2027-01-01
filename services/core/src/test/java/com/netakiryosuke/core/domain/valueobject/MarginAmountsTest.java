package com.netakiryosuke.core.domain.valueobject;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import jakarta.validation.ConstraintViolationException;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MarginAmountsTest {
    @Test
    @DisplayName("固定原価による想定粗利と再販不可返品損失を区別する")
    void calculatesApprovedMarginExamples() {
        // Given
        MarginAmounts sale = new MarginAmounts(1000, 600, 0);
        MarginAmounts resellableReturn = new MarginAmounts(0, 0, 0);
        MarginAmounts nonresellableReturn = new MarginAmounts(0, 0, 600);

        // When・Then
        Assertions.assertThat(sale.expectedGrossProfit()).isEqualTo(400);
        Assertions.assertThat(sale.expectedProfitAfterLoss()).isEqualTo(400);
        Assertions.assertThat(resellableReturn.expectedGrossProfit()).isZero();
        Assertions.assertThat(resellableReturn.expectedProfitAfterLoss()).isZero();
        Assertions.assertThat(nonresellableReturn.expectedGrossProfit()).isZero();
        Assertions.assertThat(nonresellableReturn.returnLoss()).isEqualTo(600);
        Assertions.assertThat(nonresellableReturn.expectedProfitAfterLoss()).isEqualTo(-600);
    }

    @Test
    @DisplayName("返品のみの期間の負の純売上と純想定原価を保持して符号を変えない")
    void permitsNegativePeriodTotals() {
        // Given
        MarginAmounts resellable = new MarginAmounts(-1000, -600, 0);
        MarginAmounts nonresellable = new MarginAmounts(-1000, -600, 600);

        // When・Then
        Assertions.assertThat(resellable.netProductSales()).isEqualTo(-1000);
        Assertions.assertThat(resellable.expectedCostAmount()).isEqualTo(-600);
        Assertions.assertThat(resellable.expectedGrossProfit()).isEqualTo(-400);
        Assertions.assertThat(resellable.expectedProfitAfterLoss()).isEqualTo(-400);
        Assertions.assertThat(nonresellable.expectedGrossProfit()).isEqualTo(-400);
        Assertions.assertThat(nonresellable.expectedProfitAfterLoss()).isEqualTo(-1000);
    }

    @Test
    @DisplayName("安全整数の正負両端と損失上限を正確に扱う")
    void preservesSafeIntegerBoundaries() {
        // Given
        long maximum = SalesNumbers.MAX;

        // When・Then
        Assertions.assertThat(new MarginAmounts(maximum, 0, 0).expectedProfitAfterLoss()).isEqualTo(maximum);
        Assertions.assertThat(new MarginAmounts(-maximum, 0, 0).expectedProfitAfterLoss()).isEqualTo(-maximum);
        Assertions.assertThat(new MarginAmounts(0, -maximum, maximum).expectedProfitAfterLoss()).isZero();
        Assertions.assertThat(new MarginAmounts(0, 0, maximum).expectedProfitAfterLoss()).isEqualTo(-maximum);
    }

    @Test
    @DisplayName("入力と導出値のいずれも公開可能な整数上限を超える場合は拒否する")
    void rejectsOutOfRangeAmounts() {
        // Given
        long maximum = SalesNumbers.MAX;

        // When・Then
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class).isThrownBy(() -> new MarginAmounts(maximum + 1, 0, 0));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class).isThrownBy(() -> new MarginAmounts(0, -maximum - 1, 0));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class).isThrownBy(() -> new MarginAmounts(0, 0, -1));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class).isThrownBy(() -> new MarginAmounts(0, 0, maximum + 1));
        Assertions.assertThatExceptionOfType(ArithmeticException.class)
                .isThrownBy(() -> new MarginAmounts(maximum, -1, 1));
        Assertions.assertThatExceptionOfType(ArithmeticException.class)
                .isThrownBy(() -> new MarginAmounts(-maximum, 0, 1));
        Assertions.assertThatExceptionOfType(ArithmeticException.class)
                .isThrownBy(() -> new MarginAmounts(-maximum, 1, 0));
    }

    @Test
    @DisplayName("原価や純売上や損失を文字列表現へ露出しない")
    void redactsSensitiveAmounts() {
        // Given
        MarginAmounts amounts = new MarginAmounts(1000, 600, 300);

        // When
        String rendered = amounts.toString();

        // Then
        Assertions.assertThat(rendered).isEqualTo("MarginAmounts[redacted]");
    }
}
