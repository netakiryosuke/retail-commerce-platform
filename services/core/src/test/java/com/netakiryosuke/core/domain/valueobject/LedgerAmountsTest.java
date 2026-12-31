package com.netakiryosuke.core.domain.valueobject;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import jakarta.validation.ConstraintViolationException;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LedgerAmountsTest {
    @Test
    @DisplayName("金額符号・値引後請求額・税額の関係を検証する")
    void validatesAmountRelationships() {
        // Given
        long gross = 100;
        long net = 90;

        // When・Then
        Assertions.assertThatThrownBy(() -> new LedgerAmounts(gross, 101, 0, 0, -1))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new LedgerAmounts(gross, 0, net, 11, 100))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("安全整数の正負上限を保持し上限超過を拒否する")
    void validatesNumericBounds() {
        // Given
        long limit = SalesNumbers.MAX;
        LedgerAmounts maximum = new LedgerAmounts(limit, 0, limit, 0, limit);

        // When・Then
        Assertions.assertThat(maximum.reverse().grossAmount()).isEqualTo(-limit);
        Assertions.assertThatThrownBy(() -> new LedgerAmounts(limit + 1, 0, limit + 1, 0, limit + 1))
                .isInstanceOf(ConstraintViolationException.class);
    }
}
