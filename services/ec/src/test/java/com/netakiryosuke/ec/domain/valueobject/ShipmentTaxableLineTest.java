package com.netakiryosuke.ec.domain.valueobject;

import com.netakiryosuke.ec.domain.entity.OrderLine;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShipmentTaxableLineTest {
    private static final long MAX_AMOUNT = 9_007_199_254_740_991L;
    private final UUID shipmentLineId = UUID.randomUUID();

    @Test
    @DisplayName("成立時の値引後請求額と出荷採用税率だけを使用し見積額を変更しない")
    void usesAcceptedChargeAmount() {
        // Given
        OrderLine orderLine = new OrderLine(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), "分類", "商品", 2, 500,
                PriceType.EXCLUSIVE, UUID.randomUUID(), 800, true, true, "rule-v1", 1080, 108, 108, 972);

        // When
        ShipmentTaxableLine taxableLine = ShipmentTaxableLine.fromOrderLine(shipmentLineId, orderLine, 100);

        // Then
        Assertions.assertThat(taxableLine.lineId()).isEqualTo(shipmentLineId);
        Assertions.assertThat(taxableLine.chargeAmount()).isEqualTo(972);
        Assertions.assertThat(taxableLine.taxRateBps()).isEqualTo(100);
        Assertions.assertThat(taxableLine.wholeYenTax()).isEqualTo(9);
        Assertions.assertThat(orderLine.quoteTaxRateBps()).isEqualTo(800);
        Assertions.assertThat(orderLine.chargeAmount()).isEqualTo(972);
    }

    @Test
    @DisplayName("金額と税率の上限でも有理数を正確に計算し桁あふれしない")
    void calculatesExactBoundaries() {
        // Given
        ShipmentTaxableLine taxableLine = new ShipmentTaxableLine(shipmentLineId, MAX_AMOUNT, 10000);

        // When・Then
        Assertions.assertThat(taxableLine.wholeYenTax()).isEqualTo(4_503_599_627_370_495L);
        Assertions.assertThat(taxableLine.fractionalTaxNumerator()).isEqualTo(10000);
        Assertions.assertThat(new ShipmentTaxableLine(shipmentLineId, 100, 0).wholeYenTax()).isZero();
        Assertions.assertThat(new ShipmentTaxableLine(shipmentLineId, 0, 1000).fractionalTaxNumerator()).isZero();
    }

    @Test
    @DisplayName("欠損IDと不正な金額および税率を拒否する")
    void rejectsInvalidInputs() {
        // Given
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ShipmentTaxableLine(null, 1, 100));
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> new ShipmentTaxableLine(shipmentLineId, -1, 100));
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> new ShipmentTaxableLine(shipmentLineId, MAX_AMOUNT + 1, 100));
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> new ShipmentTaxableLine(shipmentLineId, 1, -1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> new ShipmentTaxableLine(shipmentLineId, 1, 10001));
    }
}
