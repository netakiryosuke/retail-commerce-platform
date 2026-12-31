package com.netakiryosuke.inventory.domain.entity;

import com.netakiryosuke.inventory.domain.valueobject.AdjustmentId;
import com.netakiryosuke.inventory.domain.valueobject.InventoryAdjustmentKind;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InventoryAdjustmentTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final SkuId SKU_ID = new SkuId(UUID.randomUUID());
    private static final AdjustmentId ADJUSTMENT_ID = new AdjustmentId(UUID.fromString("33333333-3333-4333-8333-333333333333"));

    @Test
    @DisplayName("調整履歴はUnicodeコードポイントと必須属性、結果数量の整合を検証する")
    void validatesAdjustmentHistory() {
        // Given
        String maximumReason = "😀".repeat(128);

        // When
        InventoryAdjustment adjustment = adjustment(maximumReason, " ", 1, 1);
        // Then
        Assertions.assertThat(adjustment.reasonCode()).isEqualTo(maximumReason);
        Assertions.assertThat(adjustment.actorRef()).isEqualTo(" ");
        Assertions.assertThatThrownBy(() -> adjustment("😀".repeat(129), "actor", 1, 1))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> adjustment("", "actor", 1, 1))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> adjustment("reason", Character.toString(0), 1, 1))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> adjustment(Character.toString(Character.MIN_HIGH_SURROGATE), "actor", 1, 1))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> adjustment(null, "actor", 1, 1))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> adjustment("reason", "actor", 2, 1))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> adjustment("reason", "actor", 0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> adjustment("reason", "actor", -1, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("復元時は既存のIDとマイクロ秒時刻を保持し、より細かい時刻を拒否する")
    void preservesHistoricalIdentityAndTimestamp() {
        // Given
        Instant exact = NOW.plusNanos(123_456_000);
        Instant subMicro = NOW.plusNanos(123_456_789);

        // When
        InventoryAdjustment restored = new InventoryAdjustment(ADJUSTMENT_ID, SKU_ID, 2, 5,
                InventoryAdjustmentKind.CORRECTION, "reason", "actor", exact);

        // Then
        Assertions.assertThat(restored.id()).isEqualTo(ADJUSTMENT_ID);
        Assertions.assertThat(restored.skuId()).isEqualTo(SKU_ID);
        Assertions.assertThat(restored.occurredAt()).isEqualTo(exact);
        Assertions.assertThat(restored.delta()).isEqualTo(2);
        Assertions.assertThatThrownBy(() -> new InventoryAdjustment(ADJUSTMENT_ID, SKU_ID, 2, 5,
                InventoryAdjustmentKind.CORRECTION, "reason", "actor", subMicro))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private InventoryAdjustment adjustment(String reasonCode, String actorRef, long delta, long resultingOnHand) {
        return new InventoryAdjustment(ADJUSTMENT_ID, SKU_ID, delta, resultingOnHand,
                InventoryAdjustmentKind.RECEIPT, reasonCode, actorRef, NOW);
    }
}
