package com.netakiryosuke.inventory.domain.valueobject;

import com.netakiryosuke.inventory.domain.InventoryLimits;
import jakarta.validation.ConstraintViolationException;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InventoryReservationLineTest {
    private static final long MAX = InventoryLimits.MAX_QUANTITY;
    private final SkuId skuId = new SkuId(UUID.randomUUID());

    @Test
    @DisplayName("引当明細はSKUと正整数数量の安全整数上限を保持する")
    void retainsLine() {
        // Given
        // When
        InventoryReservationLine minimum = new InventoryReservationLine(skuId, 1);
        InventoryReservationLine maximum = new InventoryReservationLine(skuId, MAX);

        // Then
        Assertions.assertThat(minimum.skuId()).isEqualTo(skuId);
        Assertions.assertThat(minimum.quantity()).isEqualTo(1);
        Assertions.assertThat(maximum.quantity()).isEqualTo(MAX);
    }

    @Test
    @DisplayName("引当明細のSKU欠損・ゼロ・負数・安全整数超過を拒否する")
    void rejectsInvalidLine() {
        // Given
        // When
        // Then
        Assertions.assertThatThrownBy(() -> new InventoryReservationLine(null, 1))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryReservationLine(skuId, 0))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryReservationLine(skuId, -1))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryReservationLine(skuId, MAX + 1))
                .isInstanceOf(ConstraintViolationException.class);
    }

}
