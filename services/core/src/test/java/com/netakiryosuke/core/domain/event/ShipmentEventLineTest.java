package com.netakiryosuke.core.domain.event;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import jakarta.validation.ConstraintViolationException;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShipmentEventLineTest {
    private final UUID lineId = UUID.randomUUID();
    private final ProductSnapshot product = new ProductSnapshot(UUID.randomUUID(), UUID.randomUUID(), "食品", "食品");
    private final LedgerAmounts amounts = new LedgerAmounts(1080, 80, 926, 74, 1000);

    @Test
    @DisplayName("出荷明細は正本ID・元商品属性・金額を保持し原価を必要としない")
    void retainsSourceAttributes() {
        // Given
        // When
        ShipmentEventLine line = new ShipmentEventLine(lineId, SaleLineType.PRODUCT, product,
                1, amounts, 80, 9, 800);
        // Then
        Assertions.assertThat(line.lineId()).isEqualTo(lineId);
        Assertions.assertThat(line.product()).isEqualTo(product);
        Assertions.assertThat(line.amounts()).isEqualTo(amounts);
        Assertions.assertThat(line.toString()).isEqualTo("ShipmentEventLine[redacted]");
    }

    @Test
    @DisplayName("商品属性欠損と送料の複数数量・商品属性・ポイントを拒否する")
    void rejectsInconsistentLineType() {
        // Given
        LedgerAmounts shipping = new LedgerAmounts(300, 0, 273, 27, 300);
        // When・Then
        Assertions.assertThatThrownBy(() -> new ShipmentEventLine(lineId, SaleLineType.PRODUCT, null,
                1, amounts, 80, 9, 800)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new ShipmentEventLine(lineId, SaleLineType.SHIPPING, product,
                1, shipping, 0, 0, 1000)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new ShipmentEventLine(lineId, SaleLineType.SHIPPING, null,
                2, shipping, 0, 0, 1000)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new ShipmentEventLine(lineId, SaleLineType.SHIPPING, null,
                1, shipping, 0, 1, 1000)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new ShipmentEventLine(lineId, SaleLineType.SHIPPING, null,
                1, amounts, 80, 0, 800)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("赤伝符号・値引と使用ポイントの不一致・税率0の税額を拒否する")
    void rejectsInvalidAmounts() {
        // Given
        // When・Then
        Assertions.assertThatThrownBy(() -> new ShipmentEventLine(lineId, SaleLineType.PRODUCT, product,
                1, amounts.reverse(), 0, 0, 800)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new ShipmentEventLine(lineId, SaleLineType.PRODUCT, product,
                1, amounts, 79, 9, 800)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new ShipmentEventLine(lineId, SaleLineType.PRODUCT, product,
                1, amounts, 80, 9, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("数量・ポイントの安全整数上限を受理し範囲外の値と欠損を拒否する")
    void validatesBounds() {
        // Given
        LedgerAmounts maximum = new LedgerAmounts(SalesNumbers.MAX, SalesNumbers.MAX, 0, 0, 0);
        // When・Then
        Assertions.assertThat(new ShipmentEventLine(lineId, SaleLineType.PRODUCT, product, SalesNumbers.MAX,
                maximum, SalesNumbers.MAX, SalesNumbers.MAX, 10000).quantity()).isEqualTo(SalesNumbers.MAX);
        Assertions.assertThatThrownBy(() -> new ShipmentEventLine(lineId, SaleLineType.PRODUCT, product, 0,
                amounts, 80, 9, 800)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new ShipmentEventLine(lineId, SaleLineType.PRODUCT, product,
                SalesNumbers.MAX + 1, amounts, 80, 9, 800)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new ShipmentEventLine(lineId, SaleLineType.PRODUCT, product, 1,
                amounts, 80, SalesNumbers.MAX + 1, 800)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new ShipmentEventLine(lineId, SaleLineType.PRODUCT, product, 1,
                amounts, 80, 9, 10001)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new ShipmentEventLine(null, SaleLineType.PRODUCT, product, 1,
                amounts, 80, 9, 800)).isInstanceOf(ConstraintViolationException.class);
    }
}
