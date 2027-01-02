package com.netakiryosuke.core.domain.valueobject;

import jakarta.validation.ConstraintViolationException;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MarginSummaryTest {
    @Test
    @DisplayName("原価・想定損失の集計値をログ表現から秘匿し、必須項目を検証する")
    void validatesAndRedacts() {
        // Given
        SalesGroup group = new SalesGroup(SalesGrouping.MONTH, "2027-01", "2027年1月");
        MarginAmounts amounts = new MarginAmounts(1000, 600, 0);

        // When・Then
        Assertions.assertThat(new MarginSummary(group, amounts).toString()).isEqualTo("MarginSummary[redacted]");
        Assertions.assertThatThrownBy(() -> new MarginSummary(null, amounts))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new MarginSummary(group, null))
                .isInstanceOf(ConstraintViolationException.class);
    }
}
