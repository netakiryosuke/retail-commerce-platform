package com.netakiryosuke.inventory.domain.valueobject;

import com.netakiryosuke.inventory.domain.InventoryLimits;
import jakarta.validation.ConstraintViolationException;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InventoryShortageTest {
    private static final long MAX = InventoryLimits.MAX_QUANTITY;
    private final SkuId skuId = new SkuId(UUID.randomUUID());

    @Test
    @DisplayName("不足明細は要求数量と利用可能数を区別し、不足していない値を拒否する")
    void validatesShortage() {
        // Given
        // When
        InventoryShortage shortage = new InventoryShortage(skuId, MAX, 0);

        // Then
        Assertions.assertThat(shortage.skuId()).isEqualTo(skuId);
        Assertions.assertThat(shortage.requestedQuantity()).isEqualTo(MAX);
        Assertions.assertThat(shortage.availableQuantity()).isZero();
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new InventoryShortage(skuId, 1, 1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new InventoryShortage(skuId, 1, 2));
    }

    @Test
    @DisplayName("不足明細のSKU欠損・要求ゼロ・負在庫・安全整数超過を拒否する")
    void rejectsInvalidShortage() {
        // Given
        // When
        // Then
        Assertions.assertThatThrownBy(() -> new InventoryShortage(null, 1, 0))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryShortage(skuId, 0, 0))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryShortage(skuId, 1, -1))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryShortage(skuId, MAX + 1, 0))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryShortage(skuId, MAX, MAX + 1))
                .isInstanceOf(ConstraintViolationException.class);
    }
}
