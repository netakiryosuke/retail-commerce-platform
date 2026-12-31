package com.netakiryosuke.productmaster.domain.entity;

import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SkuCostTest {
    private static final UUID SKU_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant SUCCESSOR_FROM = Instant.parse("2027-02-01T00:00:00Z");

    @Test
    @DisplayName("原価版の期間は開始を含み終了を含まず、隣接期間を重複とみなさない")
    void validatesEffectivePeriods() {
        // Given
        SkuCost current = cost(600, NOW, null);
        SkuCost successor = cost(800, SUCCESSOR_FROM, null);

        // When・Then
        Assertions.assertThat(current.overlaps(successor)).isTrue();
        SkuCost closed = current.closeForSuccessor(SUCCESSOR_FROM, NOW);
        Assertions.assertThat(closed.id()).isEqualTo(current.id());
        Assertions.assertThat(closed.unitCostYen()).isEqualTo(current.unitCostYen());
        Assertions.assertThat(closed.version()).isEqualTo(1);
        Assertions.assertThat(closed.isEffectiveAt(NOW)).isTrue();
        Assertions.assertThat(closed.isEffectiveAt(SUCCESSOR_FROM)).isFalse();
        Assertions.assertThat(closed.overlaps(successor)).isFalse();
        Assertions.assertThatThrownBy(() -> cost(600, NOW, NOW)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("開始済み版の更新・遡及終了を拒否し、未来版のみ更新できる")
    void preventsRetroactiveChanges() {
        // Given
        SkuCost current = cost(600, NOW, null);
        SkuCost successor = cost(800, SUCCESSOR_FROM, null);

        // When・Then
        Assertions.assertThatThrownBy(() -> current.updateFuture(700, SUCCESSOR_FROM, null, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> current.closeForSuccessor(NOW, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(successor.updateFuture(900, SUCCESSOR_FROM, null, NOW).unitCostYen()).isEqualTo(900);
        Assertions.assertThatThrownBy(() -> successor.updateFuture(900, NOW, null, NOW))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("原価金額の境界を確認し、文字列表現に機微な値を含めない")
    void validatesCostAndProtectsStringRepresentation() {
        // Given
        long maximum = 9007199254740991L;
        long confidentialCost = 7654321;

        // When・Then
        Assertions.assertThat(cost(0, NOW, null).unitCostYen()).isZero();
        Assertions.assertThat(cost(maximum, NOW, null).unitCostYen()).isEqualTo(maximum);
        Assertions.assertThatThrownBy(() -> cost(-1, NOW, null)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> cost(maximum + 1, NOW, null))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(cost(confidentialCost, NOW, null).toString()).doesNotContain("7654321");
    }

    @Test
    @DisplayName("原価版の必須IDと版の境界を生成時に検証する")
    void validatesIdsAndVersions() {
        // Given
        UUID costId = UUID.randomUUID();

        // When・Then
        Assertions.assertThat(cost(600, NOW, null).version()).isZero();
        Assertions.assertThat(new SkuCost(costId, SKU_ID, 600, NOW, null, 1, NOW).version()).isEqualTo(1);
        Assertions.assertThatThrownBy(() -> new SkuCost(costId, SKU_ID, 600, NOW, null, -1, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new SkuCost(null, SKU_ID, 600, NOW, null, 0, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new SkuCost(costId, null, 600, NOW, null, 0, NOW))
                .isInstanceOf(ConstraintViolationException.class);
    }

    private static SkuCost cost(long amount, Instant effectiveFrom, Instant effectiveTo) {
        return new SkuCost(UUID.randomUUID(), SKU_ID, amount, effectiveFrom, effectiveTo, 0, NOW);
    }
}
