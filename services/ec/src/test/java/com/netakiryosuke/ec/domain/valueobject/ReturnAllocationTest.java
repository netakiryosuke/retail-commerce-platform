package com.netakiryosuke.ec.domain.valueobject;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReturnAllocationTest {
    @Test
    @DisplayName("元ポイントは若い通番から余りを配賦し全返品で一致する")
    void preservesOriginalPointAllocation() {
        // Given
        long first = ReturnAllocation.pointsForUnits(5, 3, 0, 1);
        long second = ReturnAllocation.pointsForUnits(5, 3, 1, 1);
        long third = ReturnAllocation.pointsForUnits(5, 3, 2, 1);
        // When・Then
        Assertions.assertThat(first).isEqualTo(2);
        Assertions.assertThat(second).isEqualTo(2);
        Assertions.assertThat(third).isEqualTo(1);
        Assertions.assertThat(first + second + third).isEqualTo(5);
        Assertions.assertThat(ReturnAllocation.pointsForUnits(1, 2, 1, 1)).isZero();
    }

    @Test
    @DisplayName("元数量を超える配賦を拒否し安全整数上限でも正確に計算する")
    void validatesQuantityBounds() {
        // Given
        long maximum = 9_007_199_254_740_991L;
        // When・Then
        Assertions.assertThat(ReturnAllocation.pointsForUnits(maximum, maximum, 0, maximum)).isEqualTo(maximum);
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> ReturnAllocation.pointsForUnits(1, 2, 2, 1));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> ReturnAllocation.pointsForUnits(-1, 2, 0, 1));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> ReturnAllocation.pointsForUnits(0, 0, 0, 1));
    }

    @Test
    @DisplayName("値引・カード請求・税内訳の不整合を拒否する")
    void rejectsUnbalancedAllocation() {
        // Given
        ReturnAllocation valid = new ReturnAllocation(100, 20, 80, 7, 73, 20, 1);
        // When・Then
        Assertions.assertThat(valid.isWithin(valid)).isTrue();
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new ReturnAllocation(100, 20, 81, 7, 74, 20, 1));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new ReturnAllocation(100, 20, 80, 7, 72, 20, 1));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new ReturnAllocation(100, 20, 80, 7, 73, 19, 1));
    }
}
