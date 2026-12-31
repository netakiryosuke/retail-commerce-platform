package com.netakiryosuke.inventory.domain.entity;

import com.netakiryosuke.inventory.domain.valueobject.AdjustmentId;
import com.netakiryosuke.inventory.domain.valueobject.InventoryAdjustmentKind;
import com.netakiryosuke.inventory.domain.valueobject.InventoryLimits;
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
    private static final AdjustmentId ADJUSTMENT_ID = new AdjustmentId(UUID.randomUUID());

    @Test
    @DisplayName("登録はゼロ残高で、入荷と棚差訂正は新しい不変の残高を生成する")
    void registersAndAdjustsStock() {
        Inventory registered = Inventory.register(SKU_ID, NOW);
        Assertions.assertThat(registered.onHand()).isZero();
        Assertions.assertThat(registered.effectiveReserved()).isZero();
        Assertions.assertThat(registered.version()).isZero();
        Inventory received = registered.adjust(10, InventoryAdjustmentKind.RECEIPT, NOW.plusSeconds(1));
        Inventory corrected = received.adjust(-3, InventoryAdjustmentKind.CORRECTION, NOW.plusSeconds(2));
        Assertions.assertThat(received.onHand()).isEqualTo(10);
        Assertions.assertThat(corrected.onHand()).isEqualTo(7);
        Assertions.assertThat(corrected.version()).isEqualTo(2);
        Assertions.assertThat(corrected.available()).isEqualTo(7);
        Assertions.assertThat(registered.onHand()).isZero();
    }

    @Test
    @DisplayName("有効引当と同数まで減らせるが、有効引当を消費する調整は拒否する")
    void preservesEffectiveReservations() {
        Inventory inventory = new Inventory(SKU_ID, 10, 7, 0, NOW);
        Inventory corrected = inventory.adjust(-3, InventoryAdjustmentKind.CORRECTION, NOW);
        Assertions.assertThat(corrected.onHand()).isEqualTo(7);
        Assertions.assertThat(corrected.available()).isZero();
        Assertions.assertThatThrownBy(() -> inventory.adjust(-4, InventoryAdjustmentKind.CORRECTION, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, 1, 2, 0, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("生成・復元で負数、null、JSON安全整数上限超過を拒否する")
    void validatesBalanceBounds() {
        long maximum = InventoryLimits.MAX_QUANTITY;
        Assertions.assertThat(new Inventory(SKU_ID, maximum, maximum, maximum, NOW).available()).isZero();
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, -1, 0, 0, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, 1, -1, 0, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, maximum + 1, 0, 0, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, 1, 0, -1, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(null, 1, 0, 0, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new SkuId(null)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, 1, 0, 0, null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("調整種別・差分、在庫と版の上限を検証する")
    void validatesAdjustmentBounds() {
        long maximum = InventoryLimits.MAX_QUANTITY;
        Inventory empty = Inventory.register(SKU_ID, NOW);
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
        Inventory full = new Inventory(SKU_ID, maximum, 0, 0, NOW);
        Assertions.assertThatThrownBy(() -> full.adjust(1, InventoryAdjustmentKind.RECEIPT, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Inventory versionLimit = new Inventory(SKU_ID, 0, 0, maximum, NOW);
        Assertions.assertThatThrownBy(() -> versionLimit.adjust(1, InventoryAdjustmentKind.RECEIPT, NOW))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("調整履歴はUnicodeコードポイントと必須属性、結果数量の整合を検証する")
    void validatesAdjustmentHistory() {
        String maximumReason = "😀".repeat(128);
        InventoryAdjustment adjustment = adjustment(maximumReason, " ", 1, 1);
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

    private InventoryAdjustment adjustment(String reasonCode, String actorRef, long delta, long resultingOnHand) {
        return new InventoryAdjustment(ADJUSTMENT_ID, SKU_ID, delta, resultingOnHand,
                InventoryAdjustmentKind.RECEIPT, reasonCode, actorRef, NOW);
    }
}
