package com.netakiryosuke.ec.domain.valueobject;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReturnQuantityAvailabilityTest {
    @Test
    @DisplayName("完了返品と未完了確保数量を差し引いた残りの数量まで申請できる")
    void reservesOnlyRemainingQuantity() {
        // Given
        ReturnQuantityAvailability availability = new ReturnQuantityAvailability(10, 3, 2);
        // When・Then
        Assertions.assertThat(availability.availableQuantity()).isEqualTo(5);
        Assertions.assertThat(availability.canReserve(5)).isTrue();
        Assertions.assertThat(availability.canReserve(6)).isFalse();
        Assertions.assertThat(availability.canReserve(0)).isFalse();
        Assertions.assertThat(availability.canReserve(-1)).isFalse();
    }

    @Test
    @DisplayName("全量が確定済み又は確保中の場合は追加申請できない")
    void rejectsAdditionalReservationAtExhaustedQuantity() {
        // Given
        ReturnQuantityAvailability availability = new ReturnQuantityAvailability(10, 6, 4);
        // When・Then
        Assertions.assertThat(availability.availableQuantity()).isZero();
        Assertions.assertThat(availability.canReserve(1)).isFalse();
        Assertions.assertThat(new ReturnQuantityAvailability(10, 10, 0).canReserve(1)).isFalse();
        Assertions.assertThat(new ReturnQuantityAvailability(10, 0, 10).canReserve(1)).isFalse();
        Assertions.assertThat(new ReturnQuantityAvailability(10, 0, 0).canReserve(10)).isTrue();
    }

    @Test
    @DisplayName("非正の元出荷数量や負の累計と元出荷数量を超過する累計を拒否する")
    void rejectsInvalidCumulativeQuantities() {
        // Given
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ReturnQuantityAvailability(0, 0, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ReturnQuantityAvailability(-1, 0, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ReturnQuantityAvailability(10, -1, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ReturnQuantityAvailability(10, 0, -1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ReturnQuantityAvailability(10, 11, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ReturnQuantityAvailability(10, 6, 5));
    }

    @Test
    @DisplayName("安全整数上限でも残り一点を正確に判定し上限超過の入力を拒否する")
    void preservesSafeIntegerBoundary() {
        // Given
        long maximum = 9_007_199_254_740_991L;
        ReturnQuantityAvailability availability = new ReturnQuantityAvailability(maximum, maximum - 2, 1);
        // When・Then
        Assertions.assertThat(availability.availableQuantity()).isEqualTo(1);
        Assertions.assertThat(availability.canReserve(1)).isTrue();
        Assertions.assertThat(availability.canReserve(2)).isFalse();
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new ReturnQuantityAvailability(maximum + 1, 0, 0));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new ReturnQuantityAvailability(maximum, maximum, maximum));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new ReturnQuantityAvailability(maximum, Long.MAX_VALUE, Long.MAX_VALUE));
    }
}
