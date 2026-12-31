package com.netakiryosuke.mockpsp.domain.valueobject;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MoneyTest {
    @Test
    @DisplayName("正額JPY整数円の最小・最大と上限超過を検証する")
    void validatesMoneyBounds() {
        // Given
        long maximum = 9007199254740991L;
        // When
        Money minimumMoney = new Money(1, Money.Currency.JPY);
        Money maximumMoney = new Money(maximum, Money.Currency.JPY);
        // Then
        Assertions.assertThat(minimumMoney.amount()).isEqualTo(1);
        Assertions.assertThat(maximumMoney.amount()).isEqualTo(maximum);
        Assertions.assertThatThrownBy(() -> new Money(0, Money.Currency.JPY)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new Money(maximum + 1, Money.Currency.JPY))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new Money(1, null)).isInstanceOf(IllegalArgumentException.class);
    }

}
