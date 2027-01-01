package com.netakiryosuke.inventory.domain.valueobject;

import com.netakiryosuke.inventory.domain.InventoryLimits;
import com.netakiryosuke.inventory.domain.entity.Inventory;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InventoryAvailabilityTest {
    private static final SkuId SKU_ID = new SkuId(UUID.randomUUID());
    private static final Instant EVALUATED_AT = Instant.parse("2027-01-01T01:02:03.123456Z");

    @Test
    @DisplayName("有効引当を引いた販売可能数には残高更新時刻ではなく評価時刻を使う")
    void derivesAvailabilityFromSnapshot() {
        // Given
        Inventory inventory = new Inventory(SKU_ID, 13, 8, 4, EVALUATED_AT.minusSeconds(60), EVALUATED_AT);

        // When
        InventoryAvailability availability = inventory.availability();

        // Then
        Assertions.assertThat(availability).isEqualTo(new InventoryAvailability(SKU_ID, 5, EVALUATED_AT));
    }

    @Test
    @DisplayName("未登録SKUは残高を作成せず同じ評価時刻の販売可能数ゼロを返す")
    void unregisteredSku() {
        // Given
        SkuId missing = new SkuId(UUID.randomUUID());

        // When
        InventoryAvailability availability = InventoryAvailability.unregistered(missing, EVALUATED_AT);

        // Then
        Assertions.assertThat(availability).isEqualTo(new InventoryAvailability(missing, 0, EVALUATED_AT));
    }

    @Test
    @DisplayName("販売可能数は安全整数の上限を含み、負数と上限超過を拒否する")
    void validatesQuantity() {
        // Given
        long maximum = InventoryLimits.MAX_QUANTITY;

        // When・Then
        Assertions.assertThat(new InventoryAvailability(SKU_ID, maximum, EVALUATED_AT).available()).isEqualTo(maximum);
        Assertions.assertThatThrownBy(() -> new InventoryAvailability(SKU_ID, -1, EVALUATED_AT))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryAvailability(SKU_ID, maximum + 1, EVALUATED_AT))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("SKUと評価時刻は必須でマイクロ秒より細かい時刻を拒否する")
    void validatesIdentityAndPrecision() {
        // Given
        Instant excessivePrecision = EVALUATED_AT.plusNanos(1);

        // When・Then
        Assertions.assertThatThrownBy(() -> new InventoryAvailability(null, 1, EVALUATED_AT))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryAvailability(SKU_ID, 1, null))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> InventoryAvailability.unregistered(SKU_ID, excessivePrecision));
    }
}
