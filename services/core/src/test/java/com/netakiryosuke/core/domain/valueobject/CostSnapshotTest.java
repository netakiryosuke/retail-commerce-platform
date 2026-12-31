package com.netakiryosuke.core.domain.valueobject;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CostSnapshotTest {
    private static final UUID COST_ID = UUID.fromString("88888888-8888-4888-8888-888888888888");

    @Test
    @DisplayName("原価乗算の安全整数・bigint範囲超過を拒否する")
    void rejectsCostOverflow() {
        // Given
        CostSnapshot maximumCost = new CostSnapshot(COST_ID, 0, SalesNumbers.MAX);

        // When・Then
        Assertions.assertThatThrownBy(() -> maximumCost.costFor(2)).isInstanceOf(ArithmeticException.class);
        Assertions.assertThatThrownBy(() -> maximumCost.costFor(SalesNumbers.MAX)).isInstanceOf(ArithmeticException.class);
    }

    @Test
    @DisplayName("原価スナップショットの文字列表現から機微な原価を除外する")
    void protectsCostRepresentation() {
        // Given
        CostSnapshot cost = new CostSnapshot(COST_ID, 7, 600);

        // When
        String representation = cost.toString();

        // Then
        Assertions.assertThat(representation).doesNotContain("600");
    }
}
