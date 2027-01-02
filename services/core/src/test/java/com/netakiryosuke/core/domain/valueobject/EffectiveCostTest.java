package com.netakiryosuke.core.domain.valueobject;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EffectiveCostTest {
    private final Instant at = Instant.parse("2027-01-01T00:00:00Z");
    private final UUID sku = UUID.randomUUID();
    private final CostSnapshot snapshot = new CostSnapshot(UUID.randomUUID(), 1, 0);
    private final EffectiveCost cost = new EffectiveCost(sku, snapshot, at, at.plusSeconds(1));

    @Test
    @DisplayName("開始境界の有効原価を採用し原価0も正当な版として扱う")
    void resolvesAtStart() {
        // Given
        // When・Then
        Assertions.assertThat(EffectiveCost.resolve(Set.of(sku), at, List.of(cost))).containsEntry(sku, snapshot);
    }

    @Test
    @DisplayName("欠損・重複・別SKU・期限切れ・適用前の原価を拒否する")
    void rejectsInvalidResults() {
        // Given
        // When・Then
        Assertions.assertThatThrownBy(() -> EffectiveCost.resolve(Set.of(sku), at, List.of()))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> EffectiveCost.resolve(Set.of(sku), at, List.of(cost, cost)))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> EffectiveCost.resolve(Set.of(UUID.randomUUID()), at, List.of(cost)))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> EffectiveCost.resolve(Set.of(sku), at.plusSeconds(1), List.of(cost)))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> EffectiveCost.resolve(Set.of(sku), at.minusSeconds(1), List.of(cost)))
                .isInstanceOf(IllegalStateException.class);
    }
}
