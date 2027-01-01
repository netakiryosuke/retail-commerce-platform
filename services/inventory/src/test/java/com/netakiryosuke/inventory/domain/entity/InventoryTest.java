package com.netakiryosuke.inventory.domain.entity;

import com.netakiryosuke.inventory.domain.InventoryLimits;
import com.netakiryosuke.inventory.domain.valueobject.InventoryAdjustmentKind;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InventoryTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final SkuId SKU_ID = new SkuId(UUID.randomUUID());

    @Test
    @DisplayName("登録はゼロ残高で、入荷と棚差訂正は新しい不変の残高を生成する")
    void registersAndAdjustsStock() {
        // Given
        Instant receivedAt = NOW.plusSeconds(1);
        Instant correctedAt = NOW.plusSeconds(2);
        Instant increasedAt = NOW.plusSeconds(3);

        // When
        Inventory registered = Inventory.register(SKU_ID, NOW);
        Inventory received = registered.adjust(10, InventoryAdjustmentKind.RECEIPT, receivedAt);
        Inventory corrected = received.adjust(-3, InventoryAdjustmentKind.CORRECTION, correctedAt);
        Inventory increased = corrected.adjust(2, InventoryAdjustmentKind.CORRECTION, increasedAt);

        // Then
        Assertions.assertThat(registered.onHand()).isZero();
        Assertions.assertThat(registered.effectiveReserved()).isZero();
        Assertions.assertThat(registered.version()).isZero();
        Assertions.assertThat(registered.skuId()).isEqualTo(SKU_ID);
        Assertions.assertThat(registered.updatedAt()).isEqualTo(NOW);
        Assertions.assertThat(registered.evaluatedAt()).isEqualTo(NOW);
        Assertions.assertThat(received.skuId()).isEqualTo(SKU_ID);
        Assertions.assertThat(received.updatedAt()).isEqualTo(receivedAt);
        Assertions.assertThat(corrected.skuId()).isEqualTo(SKU_ID);
        Assertions.assertThat(corrected.updatedAt()).isEqualTo(correctedAt);
        Assertions.assertThat(increased.skuId()).isEqualTo(SKU_ID);
        Assertions.assertThat(increased.updatedAt()).isEqualTo(increasedAt);
        Assertions.assertThat(increased.evaluatedAt()).isEqualTo(NOW);
        Assertions.assertThat(increased.onHand()).isEqualTo(9);
        Assertions.assertThat(increased.version()).isEqualTo(3);
        Assertions.assertThat(received.onHand()).isEqualTo(10);
        Assertions.assertThat(corrected.onHand()).isEqualTo(7);
        Assertions.assertThat(corrected.version()).isEqualTo(2);
        Assertions.assertThat(corrected.available()).isEqualTo(7);
        Assertions.assertThat(registered.onHand()).isZero();
    }

    @Test
    @DisplayName("有効引当と同数まで減らせるが、有効引当を消費する調整は拒否する")
    void preservesEffectiveReservations() {
        // Given
        Inventory inventory = new Inventory(SKU_ID, 10, 7, 0, NOW, NOW);

        // When
        Inventory corrected = inventory.adjust(-3, InventoryAdjustmentKind.CORRECTION, NOW);

        // Then
        Assertions.assertThat(corrected.onHand()).isEqualTo(7);
        Assertions.assertThat(corrected.available()).isZero();
        Assertions.assertThatThrownBy(() -> inventory.adjust(-4, InventoryAdjustmentKind.CORRECTION, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, 1, 2, 0, NOW, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("生成・復元で負数、null、JSON安全整数上限超過を拒否する")
    void validatesBalanceBounds() {
        // Given
        long maximum = InventoryLimits.MAX_QUANTITY;

        // When・Then
        Assertions.assertThat(new Inventory(SKU_ID, maximum, maximum, maximum, NOW, NOW).available()).isZero();
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, -1, 0, 0, NOW, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, 1, -1, 0, NOW, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, maximum + 1, 0, 0, NOW, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, 1, 0, -1, NOW, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(null, 1, 0, 0, NOW, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new SkuId(null)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, 1, 0, 0, null, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, 1, 0, 0, NOW, null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("調整種別・差分、在庫と版の上限を検証する")
    void validatesAdjustmentBounds() {
        // Given
        long maximum = InventoryLimits.MAX_QUANTITY;
        Inventory empty = Inventory.register(SKU_ID, NOW);
        Inventory full = new Inventory(SKU_ID, maximum, 0, 0, NOW, NOW);
        Inventory versionLimit = new Inventory(SKU_ID, 0, 0, maximum, NOW, NOW);

        // When・Then
        Assertions.assertThatThrownBy(() -> empty.adjust(0, InventoryAdjustmentKind.RECEIPT, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> empty.adjust(-1, InventoryAdjustmentKind.RECEIPT, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> empty.adjust(Long.MAX_VALUE, InventoryAdjustmentKind.CORRECTION, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> empty.adjust(Long.MIN_VALUE, InventoryAdjustmentKind.CORRECTION, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> empty.adjust(-1, InventoryAdjustmentKind.CORRECTION, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> full.adjust(1, InventoryAdjustmentKind.RECEIPT, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> versionLimit.adjust(1, InventoryAdjustmentKind.RECEIPT, NOW))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("復元時刻はマイクロ秒精度で保持し新規操作は評価時刻を確定する")
    void preservesTimestampPrecision() {
        // Given
        Instant exact = NOW.plusNanos(123_456_000);
        Instant subMicro = NOW.plusNanos(123_456_789);

        // When
        Inventory restored = new Inventory(SKU_ID, 3, 1, 4, exact, exact);
        Inventory registered = Inventory.register(SKU_ID, subMicro);
        Inventory adjusted = restored.adjust(1, InventoryAdjustmentKind.CORRECTION, subMicro);

        // Then
        Assertions.assertThat(restored.updatedAt()).isEqualTo(exact);
        Assertions.assertThat(registered.updatedAt()).isEqualTo(exact);
        Assertions.assertThat(registered.evaluatedAt()).isEqualTo(exact);
        Assertions.assertThat(adjusted.updatedAt()).isEqualTo(exact);
        Assertions.assertThat(adjusted.evaluatedAt()).isEqualTo(exact);
        Assertions.assertThat(adjusted.skuId()).isEqualTo(SKU_ID);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, 3, 1, 4, subMicro, exact))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, 3, 1, 4, exact, subMicro))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test
    @DisplayName("照会時の評価時刻は残高更新時刻と独立し同じ評価から販売可能数を返す")
    void retainsIndependentEvaluationTime() {
        // Given
        Instant evaluatedAt = NOW.plusSeconds(30);
        Instant adjustedAt = evaluatedAt.plusSeconds(1);

        // When
        Inventory snapshot = new Inventory(SKU_ID, 12, 5, 3, NOW, evaluatedAt);
        Inventory adjusted = snapshot.adjust(2, InventoryAdjustmentKind.RECEIPT, adjustedAt);

        // Then
        Assertions.assertThat(snapshot.updatedAt()).isEqualTo(NOW);
        Assertions.assertThat(snapshot.evaluatedAt()).isEqualTo(evaluatedAt);
        Assertions.assertThat(snapshot.available()).isEqualTo(7);
        Assertions.assertThat(snapshot.version()).isEqualTo(3);
        Assertions.assertThat(adjusted.updatedAt()).isEqualTo(adjustedAt);
        Assertions.assertThat(adjusted.evaluatedAt()).isEqualTo(evaluatedAt);
        Assertions.assertThat(adjusted.available()).isEqualTo(9);
    }
}
