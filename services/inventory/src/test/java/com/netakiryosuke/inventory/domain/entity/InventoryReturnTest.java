package com.netakiryosuke.inventory.domain.entity;

import com.netakiryosuke.inventory.domain.InventoryLimits;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReturnLine;
import com.netakiryosuke.inventory.domain.valueobject.InventoryShipmentLine;
import com.netakiryosuke.inventory.domain.valueobject.OrderId;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
import com.netakiryosuke.inventory.domain.valueobject.ReturnId;
import com.netakiryosuke.inventory.domain.valueobject.ShipmentId;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InventoryReturnTest {
    private static final Instant RECEIVED_AT = Instant.parse("2027-01-01T00:00:00.123456Z");
    private static final long MAX = InventoryLimits.MAX_QUANTITY;
    private final ReturnId returnId = new ReturnId(UUID.randomUUID());
    private final ShipmentId shipmentId = new ShipmentId(UUID.randomUUID());
    private final SkuId skuId = new SkuId(UUID.randomUUID());
    private final InventoryReturnLine line = new InventoryReturnLine(skuId, 1);

    @Test
    @DisplayName("返品入庫の識別子・元出荷・再販可数量・確定時刻を不変の履歴として保持する")
    void retainsImmutableReceipt() {
        // Given
        List<InventoryReturnLine> source = new ArrayList<>(List.of(line));

        // When
        InventoryReturn inventoryReturn = new InventoryReturn(returnId, shipmentId, source, RECEIVED_AT);
        source.clear();

        // Then
        Assertions.assertThat(inventoryReturn.returnId()).isEqualTo(returnId);
        Assertions.assertThat(inventoryReturn.originalShipmentId()).isEqualTo(shipmentId);
        Assertions.assertThat(inventoryReturn.lines()).containsExactly(line);
        Assertions.assertThat(inventoryReturn.receivedAt()).isEqualTo(RECEIVED_AT);
        Assertions.assertThatThrownBy(inventoryReturn.lines()::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("再販可数量は正の安全整数のみ、ゼロ・負数・上限超過やSKUなしを拒否する")
    void validatesResaleableQuantity() {
        // Given
        // When・Then
        Assertions.assertThat(new InventoryReturnLine(skuId, 1).quantity()).isEqualTo(1);
        Assertions.assertThat(new InventoryReturnLine(skuId, MAX).quantity()).isEqualTo(MAX);
        Assertions.assertThatThrownBy(() -> new InventoryReturnLine(skuId, 0))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryReturnLine(skuId, -1))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryReturnLine(skuId, MAX + 1))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryReturnLine(null, 1))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("返品入庫明細は1〜100件で同じSKUが重複しない")
    void validatesLineCountAndUniqueness() {
        // Given
        List<InventoryReturnLine> maximum = IntStream.range(0, 100)
                .mapToObj(index -> new InventoryReturnLine(new SkuId(UUID.randomUUID()), 1)).toList();
        List<InventoryReturnLine> tooMany = IntStream.range(0, 101)
                .mapToObj(index -> new InventoryReturnLine(new SkuId(UUID.randomUUID()), 1)).toList();

        // When・Then
        Assertions.assertThat(new InventoryReturn(returnId, shipmentId, maximum, RECEIVED_AT).lines()).hasSize(100);
        Assertions.assertThatThrownBy(() -> new InventoryReturn(returnId, shipmentId, List.of(), RECEIVED_AT))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryReturn(returnId, shipmentId, tooMany, RECEIVED_AT))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryReturn(returnId, shipmentId, null, RECEIVED_AT))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryReturn(returnId, shipmentId, Arrays.asList(line, null),
                RECEIVED_AT)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new InventoryReturn(returnId, shipmentId, List.of(line, new InventoryReturnLine(skuId, 2)), RECEIVED_AT));
    }

    @Test
    @DisplayName("返品ID・元出荷ID・入庫確定時刻の必須制約とマイクロ秒精度を検証する")
    void validatesIdentifiersAndTimestamp() {
        // Given
        List<InventoryReturnLine> lines = List.of(line);

        // When・Then
        Assertions.assertThatThrownBy(() -> new ReturnId(null)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new ShipmentId(null)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryReturn(null, shipmentId, lines, RECEIVED_AT))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryReturn(returnId, null, lines, RECEIVED_AT))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryReturn(returnId, shipmentId, lines, null))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new InventoryReturn(returnId, shipmentId, lines, RECEIVED_AT.plusNanos(1)));
    }

    @Test
    @DisplayName("複数SKUの部分返品を累積し元出荷数量のちょうど上限まで許容する")
    void acceptsPartialReturnsAtLimit() {
        // Given
        SkuId otherSkuId = new SkuId(UUID.randomUUID());
        InventoryShipment shipment = shipment(List.of(
                new InventoryShipmentLine(skuId, MAX), new InventoryShipmentLine(otherSkuId, 2)));
        InventoryReturn previous = previousReturn(List.of(new InventoryReturnLine(skuId, MAX - 1)));
        InventoryReturn current = new InventoryReturn(returnId, shipmentId,
                List.of(new InventoryReturnLine(skuId, 1), new InventoryReturnLine(otherSkuId, 2)), RECEIVED_AT);

        // When・Then
        Assertions.assertThatCode(() -> current.validateReceivableAgainst(shipment, List.of(previous)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("再販可の累積返品数量が元出荷の上限を1でも超える場合は拒否する")
    void rejectsOverReturnAtLimit() {
        // Given
        InventoryShipment shipment = shipment(List.of(new InventoryShipmentLine(skuId, MAX)));
        InventoryReturn previous = previousReturn(List.of(new InventoryReturnLine(skuId, MAX)));
        InventoryReturn current = new InventoryReturn(returnId, shipmentId, List.of(line), RECEIVED_AT);

        // When・Then
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> current.validateReceivableAgainst(shipment, List.of(previous)));
    }

    @Test
    @DisplayName("元出荷にないSKUや別出荷への付替えを拒否する")
    void rejectsUnshippedSkuAndOtherShipment() {
        // Given
        InventoryShipment shipment = shipment(List.of(new InventoryShipmentLine(skuId, 1)));
        InventoryReturn unknownSku = new InventoryReturn(returnId, shipmentId,
                List.of(new InventoryReturnLine(new SkuId(UUID.randomUUID()), 1)), RECEIVED_AT);
        InventoryReturn otherShipment = new InventoryReturn(returnId, new ShipmentId(UUID.randomUUID()),
                List.of(line), RECEIVED_AT);

        // When・Then
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> unknownSku.validateReceivableAgainst(shipment, List.of()));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> otherShipment.validateReceivableAgainst(shipment, List.of()));
    }

    @Test
    @DisplayName("同一返品IDの再入庫や重複した履歴を拒否する")
    void rejectsDuplicateReturn() {
        // Given
        InventoryShipment shipment = shipment(List.of(new InventoryShipmentLine(skuId, 10)));
        InventoryReturn previous = previousReturn(List.of(line));
        InventoryReturn current = new InventoryReturn(returnId, shipmentId, List.of(line), RECEIVED_AT);

        // When・Then
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> current.validateReceivableAgainst(shipment, List.of(current)));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> current.validateReceivableAgainst(shipment, List.of(previous, previous)));
    }

    @Test
    @DisplayName("確定済み履歴に別出荷・不正なSKU・過剰数量・欠落があれば安全に拒否する")
    void rejectsInvalidHistory() {
        // Given
        InventoryShipment shipment = shipment(List.of(new InventoryShipmentLine(skuId, 5)));
        InventoryReturn current = new InventoryReturn(returnId, shipmentId, List.of(line), RECEIVED_AT);
        InventoryReturn otherShipment = new InventoryReturn(new ReturnId(UUID.randomUUID()),
                new ShipmentId(UUID.randomUUID()), List.of(line), RECEIVED_AT);
        InventoryReturn unknownSku = previousReturn(
                List.of(new InventoryReturnLine(new SkuId(UUID.randomUUID()), 1)));
        InventoryReturn overLimit = previousReturn(List.of(new InventoryReturnLine(skuId, 6)));

        // When・Then
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> current.validateReceivableAgainst(shipment, List.of(otherShipment)));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> current.validateReceivableAgainst(shipment, List.of(unknownSku)));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> current.validateReceivableAgainst(shipment, List.of(overLimit)));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> current.validateReceivableAgainst(shipment, Arrays.asList((InventoryReturn) null)));
    }

    private InventoryShipment shipment(List<InventoryShipmentLine> lines) {
        return new InventoryShipment(shipmentId, new ReservationId(UUID.randomUUID()),
                new OrderId(UUID.randomUUID()), lines, RECEIVED_AT.minusSeconds(60));
    }

    private InventoryReturn previousReturn(List<InventoryReturnLine> lines) {
        return new InventoryReturn(new ReturnId(UUID.randomUUID()), shipmentId, lines, RECEIVED_AT.minusSeconds(1));
    }
}
