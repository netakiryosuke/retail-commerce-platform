package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.valueobject.OrderStatus;
import com.netakiryosuke.ec.domain.valueobject.PriceType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderTest {
    private final UUID orderId = UUID.fromString("01932b00-0000-7000-8000-000000000001");
    private final UUID checkoutId = UUID.randomUUID();
    private final UUID attemptId = UUID.randomUUID();
    private final UUID memberId = UUID.randomUUID();
    private final UUID authorizationId = UUID.randomUUID();
    private final UUID inventoryReservationId = UUID.randomUUID();
    private final UUID pointReservationId = UUID.randomUUID();
    private final Instant acceptedAt = Instant.parse("2026-12-30T09:55:00Z");
    private final Instant completedAt = acceptedAt.plusSeconds(60);
    private static final long MAX = 9_007_199_254_740_991L;

    @Test
    @DisplayName("成立時の税込商品額・送料・値引・請求額・予約参照と元明細を固定する")
    void acceptsFixedSnapshot() {
        // Given
        OrderLine line = line(1000, 100);
        List<OrderLine> source = new ArrayList<>(List.of(line));
        // When
        Order order = accept(source, 1000, 1200, 100, 300, 100, authorizationId, pointReservationId);
        source.clear();
        // Then
        Assertions.assertThat(order.id()).isEqualTo(orderId);
        Assertions.assertThat(order.checkoutId()).isEqualTo(checkoutId);
        Assertions.assertThat(order.attemptId()).isEqualTo(attemptId);
        Assertions.assertThat(order.memberId()).isEqualTo(memberId);
        Assertions.assertThat(order.state()).isEqualTo(OrderStatus.ACCEPTED);
        Assertions.assertThat(order.version()).isZero();
        Assertions.assertThat(order.lastTradeCompletedAt()).isNull();
        Assertions.assertThat(order.lines()).containsExactly(line);
        Assertions.assertThat(order.agreedGrossYen()).isEqualTo(1000);
        Assertions.assertThat(order.agreedChargeYen()).isEqualTo(1200);
        Assertions.assertThat(order.agreedDiscountYen()).isEqualTo(100);
        Assertions.assertThat(order.agreedShippingYen()).isEqualTo(300);
        Assertions.assertThat(order.pointTotal()).isEqualTo(100);
        Assertions.assertThat(order.pspAuthorizationId()).isEqualTo(authorizationId);
        Assertions.assertThat(order.pointReservationId()).isEqualTo(pointReservationId);
        Assertions.assertThat(order.inventoryReservationId()).isEqualTo(inventoryReservationId);
        Assertions.assertThatThrownBy(() -> order.lines().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("全額ポイント・無料商品・安全整数境界の注文が成立する")
    void acceptsZeroAndMaximum() {
        // Given
        // When
        Order allPoints = accept(List.of(line(MAX, MAX)), MAX, 0, MAX, 0, MAX, null, pointReservationId);
        Order noPoints = accept(List.of(line(MAX, 0)), MAX, MAX, 0, 0, 0, authorizationId, null);
        Order free = accept(List.of(line(0, 0)), 0, 0, 0, 0, 0, null, null);
        // Then
        Assertions.assertThat(allPoints.agreedChargeYen()).isZero();
        Assertions.assertThat(noPoints.agreedChargeYen()).isEqualTo(MAX);
        Assertions.assertThat(free.pointReservationId()).isNull();
    }

    @Test
    @DisplayName("予約と金額の不整合、送料をポイント値引きした注文、明細合計の範囲超過を拒否する")
    void rejectsInconsistentAmounts() {
        // Given
        OrderLine line = line(1000, 100);
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                accept(List.of(line), 1000, 1200, 100, 300, 100, null, pointReservationId));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                accept(List.of(line), 1000, 1200, 100, 300, 100, authorizationId, null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                accept(List.of(line), 1000, 1100, 200, 300, 200, authorizationId, pointReservationId));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                accept(List.of(line), 1001, 1200, 100, 300, 100, authorizationId, pointReservationId));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                accept(List.of(line), 1000, 1201, 100, 300, 100, authorizationId, pointReservationId));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                accept(List.of(line(0, 0)), 0, 0, 0, 0, 0, authorizationId, null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                accept(List.of(line(0, 0)), 0, 0, 0, 0, 0, null, pointReservationId));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                accept(List.of(line(MAX, 0), line(1, 0)), MAX, MAX, 0, 0, 0, authorizationId, null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                accept(List.of(line(MAX, 0)), MAX, MAX, 0, 1, 0, authorizationId, null));
    }

    @Test
    @DisplayName("他注文の明細・重複ID・元明細重複・SKU重複および空集合を拒否する")
    void rejectsInvalidLineSet() {
        // Given
        OrderLine line = line(100, 0);
        OrderLine foreign = line(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 100, 0);
        OrderLine duplicateSource = line(orderId, UUID.randomUUID(), line.sourceCheckoutLineId(),
                UUID.randomUUID(), 100, 0);
        OrderLine duplicateSku = line(orderId, UUID.randomUUID(), UUID.randomUUID(), line.skuId(), 100, 0);
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                accept(List.of(foreign), 100, 100, 0, 0, 0, authorizationId, null));
        for (OrderLine duplicate : List.of(line, duplicateSource, duplicateSku)) {
            Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                    accept(List.of(line, duplicate), 200, 200, 0, 0, 0, authorizationId, null));
        }
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                accept(List.of(), 0, 0, 0, 0, 0, null, null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                accept(Collections.singletonList(null), 0, 0, 0, 0, 0, null, null));
    }

    @Test
    @DisplayName("注文取消意思と準備開始が排他であり補償確定前は取引を完了しない")
    void cancellationTransition() {
        // Given
        Order accepted = accepted();
        // When
        Order cancelling = accepted.beginCancellation(0);
        Order cancelled = cancelling.completeCancellation(1, completedAt);
        // Then
        Assertions.assertThat(cancelling.state()).isEqualTo(OrderStatus.CANCEL_PENDING);
        Assertions.assertThat(cancelling.lastTradeCompletedAt()).isNull();
        Assertions.assertThat(cancelled.state()).isEqualTo(OrderStatus.CANCELLED);
        Assertions.assertThat(cancelled.lastTradeCompletedAt()).isEqualTo(completedAt);
        Assertions.assertThat(cancelled.version()).isEqualTo(2);
        Assertions.assertThat(cancelled.lines()).isEqualTo(accepted.lines());
        Assertions.assertThat(cancelled.agreedChargeYen()).isEqualTo(accepted.agreedChargeYen());
        Assertions.assertThatIllegalStateException().isThrownBy(() -> accepted.beginCancellation(1));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> cancelling.prepareShipment(1));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> cancelled.beginShipment(2));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> cancelling.completeCancellation(1, null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                cancelling.completeCancellation(1, acceptedAt.minusSeconds(1)));
    }

    @Test
    @DisplayName("出荷完了だけでは取引未完了であり版順に配送完了まで進み固定金額は変化しない")
    void shipmentAndDeliveryTransitions() {
        // Given
        Order accepted = accepted();
        // When
        Order preparing = accepted.prepareShipment(0);
        Order shipping = preparing.beginShipment(1);
        Order shipped = shipping.confirmShipment(2);
        Order delivered = shipped.completeDelivery(3, completedAt);
        // Then
        Assertions.assertThat(preparing.state()).isEqualTo(OrderStatus.PREPARING);
        Assertions.assertThat(shipping.state()).isEqualTo(OrderStatus.SHIPPING_PENDING);
        Assertions.assertThat(shipped.state()).isEqualTo(OrderStatus.SHIPPED);
        Assertions.assertThat(shipped.lastTradeCompletedAt()).isNull();
        Assertions.assertThat(delivered.state()).isEqualTo(OrderStatus.DELIVERED);
        Assertions.assertThat(delivered.lastTradeCompletedAt()).isEqualTo(completedAt);
        Assertions.assertThat(delivered.version()).isEqualTo(4);
        Assertions.assertThat(delivered.lines()).isEqualTo(accepted.lines());
        Assertions.assertThat(delivered.agreedChargeYen()).isEqualTo(accepted.agreedChargeYen());
        Assertions.assertThatIllegalStateException().isThrownBy(() -> preparing.beginCancellation(1));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> preparing.beginShipment(0));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> shipping.completeDelivery(2, completedAt));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> shipped.confirmShipment(3));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> delivered.completeDelivery(4, completedAt));
    }

    @Test
    @DisplayName("決済異常の状態で出荷・別請求・顧客取消へ遷移できない")
    void paymentAttentionIsNotShipmentSuccess() {
        // Given
        Order shipping = accepted().prepareShipment(0).beginShipment(1);
        // When
        Order attention = shipping.markPaymentAttention(2);
        // Then
        Assertions.assertThat(attention.state()).isEqualTo(OrderStatus.PAYMENT_ATTENTION);
        Assertions.assertThat(attention.lastTradeCompletedAt()).isNull();
        Assertions.assertThatIllegalStateException().isThrownBy(() -> attention.confirmShipment(3));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> attention.beginCancellation(3));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> attention.beginShipment(3));
    }

    @Test
    @DisplayName("復元経路も制約を検査し、版上限を超える遷移を拒否する")
    void validatesRestoration() {
        // Given
        OrderLine line = line(100, 0);
        Order restored = restore(OrderStatus.ACCEPTED, null, MAX, List.of(line));
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> restored.prepareShipment(MAX));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                restore(OrderStatus.CANCELLED, null, 2, List.of(line)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                restore(OrderStatus.SHIPPED, completedAt, 3, List.of(line)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                restore(OrderStatus.DELIVERED, acceptedAt.minusSeconds(1), 4, List.of(line)));
    }

    private Order accepted() {
        return accept(List.of(line(100, 0)), 100, 100, 0, 0, 0, authorizationId, null);
    }

    private Order accept(List<OrderLine> lines, long gross, long charge, long discount, long shipping,
            long points, UUID authorization, UUID pointReservation) {
        return Order.accept(orderId, "DEMO-001", checkoutId, attemptId, memberId, gross, charge, discount, shipping,
                points, "earn-v1", authorization, inventoryReservationId, pointReservation, acceptedAt, lines);
    }

    private Order restore(OrderStatus state, Instant lastTradeCompletedAt, long version, List<OrderLine> lines) {
        return new Order(orderId, "DEMO-001", checkoutId, attemptId, memberId, state, lastTradeCompletedAt,
                100, 100, 0, 0, 0, "earn-v1", authorizationId, inventoryReservationId, null, acceptedAt,
                version, lines);
    }

    private OrderLine line(long gross, long points) {
        return line(orderId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), gross, points);
    }

    private OrderLine line(UUID parentId, UUID lineId, UUID sourceLineId, UUID skuId, long gross, long points) {
        return new OrderLine(parentId, lineId, sourceLineId, skuId, UUID.randomUUID(), "分類", "商品", 1, gross,
                PriceType.INCLUSIVE, UUID.randomUUID(), 800, true, true, "rule-v1", gross, points, points,
                gross - points);
    }
}
