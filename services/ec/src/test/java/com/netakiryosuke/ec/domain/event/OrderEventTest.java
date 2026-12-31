package com.netakiryosuke.ec.domain.event;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderEventTest {
    private static final UUID EVENT_ID = UUID.fromString("018f0000-0000-7000-8000-000000000001");
    private static final UUID ORDER_ID = UUID.fromString("018f0000-0000-7000-8000-000000000002");
    private static final UUID MEMBER_ID = UUID.fromString("018f0000-0000-7000-8000-000000000003");

    @Test
    @DisplayName("新規イベントIDにv7以外を認めず、成立イベントの順序1を強制する")
    void invalidIdentityOrSequence() {
        // Given
        OrderEvent.Accepted accepted = new OrderEvent.Accepted(ORDER_ID, null, 0);
        // When
        Throwable wrongVariant = Assertions.catchThrowable(() -> new OrderEvent(
                UUID.fromString("018f0000-0000-7000-4000-000000000001"),
                ORDER_ID, MEMBER_ID, 1, Instant.EPOCH, "correlation", accepted));
        Throwable wrongVersion = Assertions.catchThrowable(() -> new OrderEvent(UUID.randomUUID(),
                ORDER_ID, MEMBER_ID, 1, Instant.EPOCH, "correlation", accepted));
        Throwable wrongSequence = Assertions.catchThrowable(() -> new OrderEvent(EVENT_ID,
                ORDER_ID, MEMBER_ID, 2, Instant.EPOCH, "correlation", accepted));
        // Then
        Assertions.assertThat(wrongVariant).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(wrongVersion).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(wrongSequence).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("既存のv4正本参照は再採番せずcanonical UUIDのまま扱う")
    void acceptsExistingV4References() {
        // Given
        UUID existingOrder = UUID.fromString("11111111-1111-4111-8111-111111111111");
        UUID existingMember = UUID.fromString("22222222-2222-4222-8222-222222222222");
        UUID existingCheckout = UUID.fromString("33333333-3333-4333-8333-333333333333");
        // When
        OrderEvent event = new OrderEvent(EVENT_ID, existingOrder, existingMember, 1,
                Instant.EPOCH, "correlation", new OrderEvent.Accepted(existingCheckout, null, 0));
        // Then
        Assertions.assertThat(event.orderId()).isEqualTo(existingOrder);
        Assertions.assertThat(event.memberId()).isEqualTo(existingMember);
        Assertions.assertThat(((OrderEvent.Accepted) event.payload()).checkoutId()).isEqualTo(existingCheckout);
    }

    @Test
    @DisplayName("不透明な取消操作IDを正規化せず保持し同じ業務キーを得る")
    void cancellationPreservesOperationIdentity() {
        // Given
        String cancellationId = " 取消 " + "𠮷".repeat(196);
        OrderEvent.Cancelled cancelled = new OrderEvent.Cancelled(cancellationId, null, 0);
        // When
        OrderEvent event = new OrderEvent(EVENT_ID, ORDER_ID, MEMBER_ID, 2,
                Instant.EPOCH, "correlation", cancelled);
        // Then
        Assertions.assertThat(cancelled.cancellationId()).isEqualTo(cancellationId);
        Assertions.assertThat(event.businessKey()).isEqualTo("ordercancelled:" + ORDER_ID);
        Assertions.assertThatThrownBy(() -> new OrderEvent.Cancelled("𠮷".repeat(201), null, 0))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new OrderEvent.Cancelled(String.valueOf((char) 0xD800), null, 0))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new OrderEvent.Cancelled("invalid" + (char) 0 + "text", null, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("予約参照と使用ポイントの不整合、金額の安全整数超過を拒絶する")
    void invalidReservationOrAmounts() {
        // Given
        long unsafeAmount = 9_007_199_254_740_992L;
        // When
        Throwable missingReservation = Assertions.catchThrowable(() -> new OrderEvent.Accepted(ORDER_ID, null, 1));
        Throwable unusedReservation = Assertions.catchThrowable(() -> new OrderEvent.Accepted(ORDER_ID, ORDER_ID, 0));
        Throwable unsafe = Assertions.catchThrowable(() -> new OrderEvent.Amounts(
                unsafeAmount, 0, unsafeAmount, 0, unsafeAmount));
        Throwable inconsistent = Assertions.catchThrowable(() -> new OrderEvent.Amounts(100, 20, 90, 0, 90));
        // Then
        Assertions.assertThat(missingReservation).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(unusedReservation).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(unsafe).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(inconsistent).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("同じ注文の複数返品は返品IDごとに別の業務キーとなる")
    void refundIdentityIsUniquePerReturn() {
        // Given
        OrderEvent.Amounts amounts = new OrderEvent.Amounts(100, 0, 100, 10, 90);
        OrderEvent.RefundLine line = new OrderEvent.RefundLine(EVENT_ID, OrderEvent.LineType.PRODUCT,
                1, 1, amounts, 1000, 0, 0);
        UUID firstReturnId = UUID.fromString("018f0000-0000-7000-8000-000000000005");
        UUID secondReturnId = UUID.fromString("018f0000-0000-7000-8000-000000000006");
        OrderEvent.Refunded firstReturn = new OrderEvent.Refunded(firstReturnId, ORDER_ID,
                amounts, 0, 0, List.of(line));
        OrderEvent.Refunded secondReturn = new OrderEvent.Refunded(secondReturnId, ORDER_ID,
                amounts, 0, 0, List.of(line));
        // When
        OrderEvent first = new OrderEvent(EVENT_ID, ORDER_ID, MEMBER_ID, 3,
                Instant.EPOCH, "correlation", firstReturn);
        OrderEvent second = new OrderEvent(UUID.fromString("018f0000-0000-7000-8000-000000000007"),
                ORDER_ID, MEMBER_ID, 4, Instant.EPOCH, "correlation", secondReturn);
        // Then
        Assertions.assertThat(first.businessKey()).isEqualTo("returnrefunded:" + firstReturnId);
        Assertions.assertThat(second.businessKey()).isEqualTo("returnrefunded:" + secondReturnId);
    }

    @Test
    @DisplayName("送料行のポイント利用と返品数量超過・出荷合計不一致を拒絶する")
    void invalidLineOrTotals() {
        // Given
        OrderEvent.Amounts amounts = new OrderEvent.Amounts(100, 0, 100, 10, 90);
        OrderEvent.ShipmentLine line = new OrderEvent.ShipmentLine(EVENT_ID, OrderEvent.LineType.SHIPPING,
                null, 1, amounts, 1000, 0, 0);
        // When
        Throwable badTotal = Assertions.catchThrowable(() -> new OrderEvent.Shipped(ORDER_ID, null,
                new OrderEvent.Amounts(200, 0, 200, 20, 180), 0, "v1", List.of(line)));
        Throwable badShipping = Assertions.catchThrowable(() -> new OrderEvent.ShipmentLine(EVENT_ID,
                OrderEvent.LineType.SHIPPING, null, 2, amounts, 1000, 0, 0));
        Throwable badRefund = Assertions.catchThrowable(() -> new OrderEvent.RefundLine(EVENT_ID,
                OrderEvent.LineType.PRODUCT, 1, 2, amounts, 1000, 0, 0));
        // Then
        Assertions.assertThat(badTotal).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(badShipping).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(badRefund).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("出荷イベントの明細は元リストの変更に影響されず不変のまま保持する")
    void immutableShipmentLines() {
        // Given
        OrderEvent.Amounts amounts = new OrderEvent.Amounts(100, 0, 100, 10, 90);
        OrderEvent.ShipmentLine line = new OrderEvent.ShipmentLine(EVENT_ID, OrderEvent.LineType.SHIPPING,
                null, 1, amounts, 1000, 0, 0);
        List<OrderEvent.ShipmentLine> original = new ArrayList<>(List.of(line));
        // When
        OrderEvent.Shipped shipped = new OrderEvent.Shipped(ORDER_ID, null, amounts, 0, "v1", original);
        original.clear();
        // Then
        Assertions.assertThat(shipped.lines()).containsExactly(line);
        Assertions.assertThatThrownBy(() -> shipped.lines().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("Domain生成時に必須・数値・Unicodeの局所制約を検査し、入力値を例外に出さない")
    void localConstraintsAtConstruction() {
        // Given
        String sensitive = "fixture-sensitive-" + "𠮷".repeat(200);
        // When
        Throwable missing = Assertions.catchThrowable(() -> new OrderEvent.Accepted(null, null, 0));
        Throwable negative = Assertions.catchThrowable(() -> new OrderEvent.Accepted(ORDER_ID, null, -1));
        Throwable longText = Assertions.catchThrowable(() -> new OrderEvent.Cancelled(sensitive, null, 0));
        Throwable emptyText = Assertions.catchThrowable(() -> new OrderEvent.Cancelled("", null, 0));
        // Then
        Assertions.assertThat(missing).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(negative).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(longText).isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining(sensitive);
        Assertions.assertThat(emptyText).isInstanceOf(IllegalArgumentException.class);
    }
}
