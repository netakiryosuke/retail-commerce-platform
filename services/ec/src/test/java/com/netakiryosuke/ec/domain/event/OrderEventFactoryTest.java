package com.netakiryosuke.ec.domain.event;

import com.netakiryosuke.ec.domain.entity.Order;
import com.netakiryosuke.ec.domain.entity.Shipment;
import com.netakiryosuke.ec.domain.entity.ShipmentLine;
import com.netakiryosuke.ec.domain.service.ShipmentSettlementDomainService;
import com.netakiryosuke.ec.domain.service.ShipmentTaxDomainService;
import com.netakiryosuke.ec.domain.valueobject.OrderStatus;
import com.netakiryosuke.ec.domain.valueobject.ShipmentEarnRule;
import com.netakiryosuke.ec.domain.valueobject.ShipmentLineTax;
import com.netakiryosuke.ec.domain.valueobject.ShipmentState;
import com.netakiryosuke.ec.domain.valueobject.ShipmentTaxableLine;
import com.netakiryosuke.ec.test.support.ShipmentFixtures;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderEventFactoryTest {
    private final ShipmentSettlementDomainService settlement =
            new ShipmentSettlementDomainService(new ShipmentTaxDomainService());

    @Test
    @DisplayName("成立から取消まで正本予約・注文・会員の識別子と各確定時刻を保持する")
    void acceptedAndCancelled() {
        // Given
        Order order = accepted(230, 10, 110);
        Instant completion = order.acceptedAt().plusSeconds(30);
        Order cancelled = order.beginCancellation(0).completeCancellation(1, completion);
        // When
        OrderEvent first = OrderEvent.accepted(ShipmentFixtures.id(30), "correlation", order);
        OrderEvent second = OrderEvent.cancelled(ShipmentFixtures.id(31), "correlation", cancelled, " opaque ");
        // Then
        Assertions.assertThat(first).isEqualTo(new OrderEvent(ShipmentFixtures.id(30), order.id(), order.memberId(),
                1, order.acceptedAt(), "correlation",
                new OrderEvent.Accepted(order.checkoutId(), order.pointReservationId(), 10)));
        Assertions.assertThat(second).isEqualTo(new OrderEvent(ShipmentFixtures.id(31), order.id(), order.memberId(),
                2, completion, "correlation", new OrderEvent.Cancelled(" opaque ", order.pointReservationId(), 10)));
        Assertions.assertThat(first.businessKey()).isEqualTo("orderaccepted:" + order.id());
        Assertions.assertThat(second.businessKey()).isEqualTo("ordercancelled:" + order.id());
    }

    @Test
    @DisplayName("出荷時の独立明細ID・確定税率・配賦済み金額・付与ポイントを改変せず送料も区別する")
    void shippedPreservesConfirmedValues() {
        // Given
        Order pending = ShipmentFixtures.order(230, 10, 110);
        Shipment shipment = confirmed(pending);
        Order shipped = pending.confirmShipment(2);
        // When
        OrderEvent event = OrderEvent.shipped(ShipmentFixtures.id(30), "correlation", shipped, shipment);
        // Then
        Assertions.assertThat(event.orderId()).isEqualTo(shipped.id());
        Assertions.assertThat(event.memberId()).isEqualTo(shipped.memberId());
        Assertions.assertThat(event.orderSequence()).isEqualTo(2);
        Assertions.assertThat(event.occurredAt()).isEqualTo(shipment.shippedAt());
        Assertions.assertThat(event.businessKey()).isEqualTo("ordershipped:" + shipment.id());
        OrderEvent.Shipped payload = (OrderEvent.Shipped) event.payload();
        Assertions.assertThat(payload.shipmentId()).isEqualTo(shipment.id());
        Assertions.assertThat(payload.pointReservationId()).isEqualTo(shipped.pointReservationId());
        Assertions.assertThat(payload.earnRuleVersion()).isEqualTo("rule");
        Assertions.assertThat(payload.amounts()).isEqualTo(new OrderEvent.Amounts(340, 10, 330, 30, 300));
        Assertions.assertThat(payload.earnedPoints()).isEqualTo(2);
        Assertions.assertThat(payload.lines()).containsExactlyInAnyOrder(
                new OrderEvent.ShipmentLine(ShipmentFixtures.id(21), OrderEvent.LineType.PRODUCT,
                        new OrderEvent.ProductReference(shipped.lines().getFirst().skuId(), "商品",
                                shipped.lines().getFirst().commonCategoryId(), "分類"), 1,
                        new OrderEvent.Amounts(230, 10, 220, 20, 200), 1000, 10, 2),
                new OrderEvent.ShipmentLine(ShipmentFixtures.id(24), OrderEvent.LineType.SHIPPING, null,
                        1, new OrderEvent.Amounts(110, 0, 110, 10, 100), 1000, 0, 0));
    }

    @Test
    @DisplayName("0ポイントは架空の予約を作らず、全額ポイントでも架空のcaptureを必要としない")
    void handlesZeroPointsAndZeroCharge() {
        // Given
        Order noPoints = accepted(110, 0, 0);
        Order pending = ShipmentFixtures.order(110, 110, 0);
        Shipment shipment = Shipment.start(ShipmentFixtures.id(20), pending, "staff");
        List<ShipmentLine> lines = settlement.settle(shipment.id(), pending, Map.of(pending.lines().getFirst().lineId(),
                new ShipmentTaxableLine(ShipmentFixtures.id(21), 0, 1000)), null, "rule", 100, 1);
        Shipment confirmed = shipment.confirm(pending, ShipmentFixtures.id(23), pending.acceptedAt(),
                LocalDate.of(2027, 1, 1), lines, new ShipmentEarnRule("rule", 100, 1), 0);
        // When
        OrderEvent.Accepted first = (OrderEvent.Accepted) OrderEvent.accepted(ShipmentFixtures.id(30),
                "correlation", noPoints).payload();
        OrderEvent.Shipped second = (OrderEvent.Shipped) OrderEvent.shipped(ShipmentFixtures.id(31),
                "correlation", pending.confirmShipment(2), confirmed).payload();
        // Then
        Assertions.assertThat(first.pointReservationId()).isNull();
        Assertions.assertThat(first.reservedPoints()).isZero();
        Assertions.assertThat(second.amounts()).isEqualTo(new OrderEvent.Amounts(110, 110, 0, 0, 0));
        Assertions.assertThat(second.pointReservationId()).isEqualTo(pending.pointReservationId());
    }

    @Test
    @DisplayName("未確定と取消済み注文から出荷イベントを生成せず、元注文金額・明細の不一致を拒否する")
    void rejectsConflictingSnapshots() {
        // Given
        Order pending = ShipmentFixtures.order(230, 10, 110);
        Order shipped = pending.confirmShipment(2);
        Shipment shipment = confirmed(pending);
        Order different = ShipmentFixtures.order(231, 10, 110).confirmShipment(2);
        Order cancelled = accepted(230, 10, 110).beginCancellation(0).completeCancellation(1, pending.acceptedAt());
        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> OrderEvent.accepted(
                ShipmentFixtures.id(30), "correlation", pending));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> OrderEvent.cancelled(
                ShipmentFixtures.id(30), "correlation", pending, "operation"));
        for (Order wrong : List.of(pending, cancelled)) {
            Assertions.assertThatIllegalStateException().isThrownBy(() -> OrderEvent.shipped(
                    ShipmentFixtures.id(30), "correlation", wrong, shipment));
        }
        Assertions.assertThatIllegalStateException().isThrownBy(() -> OrderEvent.shipped(
                ShipmentFixtures.id(30), "correlation", shipped,
                Shipment.start(ShipmentFixtures.id(20), pending, "staff")));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> OrderEvent.shipped(
                ShipmentFixtures.id(30), "correlation", different, shipment));
    }

    @Test
    @DisplayName("復元済みUUIDv4出荷行を再採番せず、異なる出荷ルールを拒否する")
    void restoredSnapshots() {
        // Given
        Order pending = ShipmentFixtures.order(230, 10, 110);
        Shipment shipment = confirmed(pending);
        ShipmentLine original = shipment.lines().stream().filter(line -> !line.isShipping()).findFirst().orElseThrow();
        UUID legacyId = UUID.fromString("11111111-1111-4111-8111-111111111111");
        ShipmentLine legacy = new ShipmentLine(shipment.id(), original.sourceOrderLine(),
                new ShipmentLineTax(
                        new ShipmentTaxableLine(legacyId, original.chargeAmount(), 1000), original.taxAmount()),
                original.earnedPoints());
        List<ShipmentLine> restoredLines = List.of(legacy,
                shipment.lines().stream().filter(ShipmentLine::isShipping).findFirst().orElseThrow());
        Shipment restored = new Shipment(shipment.id(), shipment.orderId(), ShipmentState.CONFIRMED,
                shipment.captureId(), shipment.inventoryShipmentId(), "staff", "rule", shipment.shippedAt(),
                shipment.operationalDate(), shipment.version(), restoredLines);
        Shipment wrongRule = new Shipment(shipment.id(), shipment.orderId(), ShipmentState.CONFIRMED,
                shipment.captureId(), shipment.inventoryShipmentId(), "staff", "wrong", shipment.shippedAt(),
                shipment.operationalDate(), shipment.version(), restoredLines);
        Order shipped = pending.confirmShipment(2);
        // When
        OrderEvent.Shipped payload = (OrderEvent.Shipped) OrderEvent.shipped(ShipmentFixtures.id(30),
                "correlation", shipped, restored).payload();
        // Then
        Assertions.assertThat(payload.lines()).extracting(OrderEvent.ShipmentLine::lineId).contains(legacyId);
        Assertions.assertThatIllegalStateException().isThrownBy(() -> OrderEvent.shipped(ShipmentFixtures.id(30),
                "correlation", shipped, wrongRule));
    }

    private Shipment confirmed(Order order) {
        Shipment pending = Shipment.start(ShipmentFixtures.id(20), order, "staff");
        Shipment captured = pending.markCaptured(order, ShipmentFixtures.id(22), order.agreedChargeYen(), 0);
        List<ShipmentLine> lines = settlement.settle(pending.id(), order, Map.of(order.lines().getFirst().lineId(),
                new ShipmentTaxableLine(ShipmentFixtures.id(21), 220, 1000)),
                new ShipmentTaxableLine(ShipmentFixtures.id(24), 110, 1000), "rule", 100, 1);
        return captured.confirm(order, ShipmentFixtures.id(23), order.acceptedAt().plusSeconds(20),
                LocalDate.of(2027, 1, 1), lines, new ShipmentEarnRule("rule", 100, 1), 1);
    }

    private Order accepted(long gross, long points, long shipping) {
        Order fixture = ShipmentFixtures.order(gross, points, shipping);
        return new Order(fixture.id(), fixture.orderNumber(), fixture.checkoutId(), fixture.attemptId(),
                fixture.memberId(), OrderStatus.ACCEPTED, null, fixture.agreedGrossYen(), fixture.agreedChargeYen(),
                fixture.agreedDiscountYen(), fixture.agreedShippingYen(), fixture.pointTotal(), fixture.earnedRuleVersion(),
                fixture.pspAuthorizationId(), fixture.inventoryReservationId(), fixture.pointReservationId(),
                fixture.acceptedAt(), 0, fixture.lines());
    }
}
