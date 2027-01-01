package com.netakiryosuke.inventory.domain.entity;

import com.netakiryosuke.inventory.domain.InventoryLimits;
import com.netakiryosuke.inventory.domain.valueobject.InventoryShipmentLine;
import com.netakiryosuke.inventory.domain.valueobject.OrderId;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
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

class InventoryShipmentTest {
    private static final Instant SHIPPED_AT = Instant.parse("2027-01-01T00:00:00.123456Z");
    private static final long MAX = InventoryLimits.MAX_QUANTITY;
    private final ShipmentId shipmentId = new ShipmentId(UUID.randomUUID());
    private final ReservationId reservationId = new ReservationId(UUID.randomUUID());
    private final OrderId orderId = new OrderId(UUID.randomUUID());
    private final SkuId skuId = new SkuId(UUID.randomUUID());
    private final InventoryShipmentLine line = new InventoryShipmentLine(skuId, 1);

    @Test
    @DisplayName("出荷の識別子・正式引当・注文・出荷数量・確定時刻を不変の履歴として保持する")
    void retainsImmutableShipment() {
        // Given
        List<InventoryShipmentLine> source = new ArrayList<>(List.of(line));

        // When
        InventoryShipment inventoryShipment = new InventoryShipment(shipmentId, reservationId, orderId,
                source, SHIPPED_AT);
        source.clear();

        // Then
        Assertions.assertThat(inventoryShipment.shipmentId()).isEqualTo(shipmentId);
        Assertions.assertThat(inventoryShipment.reservationId()).isEqualTo(reservationId);
        Assertions.assertThat(inventoryShipment.orderId()).isEqualTo(orderId);
        Assertions.assertThat(inventoryShipment.lines()).containsExactly(line);
        Assertions.assertThat(inventoryShipment.shippedAt()).isEqualTo(SHIPPED_AT);
        Assertions.assertThatThrownBy(inventoryShipment.lines()::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("出荷数量は正の安全整数のみ、ゼロ・負数・上限超過やSKUなしを拒否する")
    void validatesShippedQuantity() {
        // Given
        // When・Then
        Assertions.assertThat(new InventoryShipmentLine(skuId, 1).quantity()).isEqualTo(1);
        Assertions.assertThat(new InventoryShipmentLine(skuId, MAX).quantity()).isEqualTo(MAX);
        Assertions.assertThatThrownBy(() -> new InventoryShipmentLine(skuId, 0))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryShipmentLine(skuId, -1))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryShipmentLine(skuId, MAX + 1))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryShipmentLine(null, 1))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("出荷明細は1〜100件で同じSKUが重複しない")
    void validatesLineCountAndUniqueness() {
        // Given
        List<InventoryShipmentLine> maximum = IntStream.range(0, 100)
                .mapToObj(index -> new InventoryShipmentLine(new SkuId(UUID.randomUUID()), 1)).toList();
        List<InventoryShipmentLine> tooMany = IntStream.range(0, 101)
                .mapToObj(index -> new InventoryShipmentLine(new SkuId(UUID.randomUUID()), 1)).toList();

        // When・Then
        Assertions.assertThat(new InventoryShipment(shipmentId, reservationId, orderId, maximum, SHIPPED_AT).lines())
                .hasSize(100);
        Assertions.assertThatThrownBy(() -> new InventoryShipment(shipmentId, reservationId, orderId, List.of(), SHIPPED_AT))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryShipment(shipmentId, reservationId, orderId, tooMany, SHIPPED_AT))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryShipment(shipmentId, reservationId, orderId, null, SHIPPED_AT))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryShipment(shipmentId, reservationId, orderId,
                Arrays.asList(line, null), SHIPPED_AT)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new InventoryShipment(shipmentId, reservationId, orderId,
                        List.of(line, new InventoryShipmentLine(skuId, 2)), SHIPPED_AT));
    }

    @Test
    @DisplayName("出荷ID・正式引当ID・注文ID・出荷確定時刻の必須制約とマイクロ秒精度を検証する")
    void validatesIdentifiersAndTimestamp() {
        // Given
        List<InventoryShipmentLine> lines = List.of(line);

        // When・Then
        Assertions.assertThatThrownBy(() -> new ShipmentId(null)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryShipment(null, reservationId, orderId, lines, SHIPPED_AT))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryShipment(shipmentId, null, orderId, lines, SHIPPED_AT))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryShipment(shipmentId, reservationId, null, lines, SHIPPED_AT))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryShipment(shipmentId, reservationId, orderId, lines, null))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new InventoryShipment(shipmentId, reservationId, orderId, lines, SHIPPED_AT.plusNanos(1)));
    }
}
