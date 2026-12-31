package com.netakiryosuke.productmaster.domain.valueobject;

import jakarta.validation.ConstraintViolationException;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StandardPriceTest {
    @Test
    @DisplayName("価格は整数円の境界と税区分を検証する")
    void validatesPriceContract() {
        // Given
        long maximum = 9007199254740991L;

        // When・Then
        Assertions.assertThat(new StandardPrice(0, StandardPriceType.EXCLUSIVE).yen()).isZero();
        Assertions.assertThat(new StandardPrice(maximum, StandardPriceType.INCLUSIVE).yen())
                .isEqualTo(maximum);
        Assertions.assertThatThrownBy(() -> new StandardPrice(-1, StandardPriceType.INCLUSIVE))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new StandardPrice(maximum + 1, StandardPriceType.INCLUSIVE))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new StandardPrice(0, null)).isInstanceOf(ConstraintViolationException.class);
    }
}
