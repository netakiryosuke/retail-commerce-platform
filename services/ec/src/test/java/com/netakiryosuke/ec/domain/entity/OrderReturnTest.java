package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.valueobject.InspectedOrderReturnLine;
import com.netakiryosuke.ec.domain.valueobject.PriceType;
import com.netakiryosuke.ec.domain.valueobject.ReturnAllocation;
import com.netakiryosuke.ec.domain.valueobject.ReturnAllocationSource;
import com.netakiryosuke.ec.domain.valueobject.ReturnQuantityAvailability;
import com.netakiryosuke.ec.domain.valueobject.ReturnRequesterKind;
import com.netakiryosuke.ec.domain.valueobject.ReturnStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderReturnTest {
    private static final UUID RETURN_ID = UUID.fromString("018f3b70-43a6-7000-8000-000000000001");
    private static final UUID SHIPMENT_ID = UUID.randomUUID();
    private static final UUID ORIGINAL_LINE_ID = UUID.randomUUID();
    private static final Instant REQUESTED_AT = Instant.parse("2026-12-01T00:00:00Z");

    @Test
    @DisplayName("一部承認で差分を解放し金融不明中は確保し、金融確定で完了数量へ移す")
    void separatesQuantityReservationAndFinance() {
        // Given
        OrderReturn requested = requested();
        OrderReturn approved = requested.inspect(List.of(inspection(1, 1)), "staff", REQUESTED_AT, "CHECKED", 0);
        ReturnAllocation original = new ReturnAllocation(300, 3, 297, 27, 270, 3, 3);
        ReturnAllocationSource source = new ReturnAllocationSource(SHIPMENT_ID, ORIGINAL_LINE_ID, 3, 0, original, original);
        // When
        OrderReturn pending = approved.beginRefund(List.of(source), 1);
        OrderReturn refunded = pending.confirmRefund(2);
        OrderReturn completed = refunded.complete(true, 3);
        // Then
        Assertions.assertThat(requested.reservedQuantity(ORIGINAL_LINE_ID)).isEqualTo(3);
        Assertions.assertThat(approved.reservedQuantity(ORIGINAL_LINE_ID)).isEqualTo(1);
        Assertions.assertThat(pending.reservedQuantity(ORIGINAL_LINE_ID)).isEqualTo(1);
        Assertions.assertThat(pending.completedQuantity(ORIGINAL_LINE_ID)).isZero();
        Assertions.assertThat(refunded.reservedQuantity(ORIGINAL_LINE_ID)).isZero();
        Assertions.assertThat(refunded.completedQuantity(ORIGINAL_LINE_ID)).isEqualTo(1);
        Assertions.assertThat(completed.state()).isEqualTo(ReturnStatus.COMPLETED);
        Assertions.assertThatIllegalStateException().isThrownBy(() -> refunded.complete(false, 3));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> pending.cancel(2));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> pending.confirmRefund(1));
    }

    @Test
    @DisplayName("却下と承認前取消だけは確保数量を解放する")
    void releasesRejectedOrCancelledQuantity() {
        // Given
        OrderReturn requested = requested();
        // When
        OrderReturn rejected = requested.inspect(List.of(inspection(0, 0)), "staff", REQUESTED_AT, "REJECTED", 0);
        OrderReturn cancelled = requested.cancel(0);
        // Then
        Assertions.assertThat(rejected.state()).isEqualTo(ReturnStatus.REJECTED);
        Assertions.assertThat(rejected.reservedQuantity(ORIGINAL_LINE_ID)).isZero();
        Assertions.assertThat(cancelled.reservedQuantity(ORIGINAL_LINE_ID)).isZero();
        Assertions.assertThat(cancelled.decidedAt()).isNull();
        Assertions.assertThatIllegalStateException().isThrownBy(() -> rejected.cancel(1));
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> requested.inspect(List.of(), "staff", REQUESTED_AT, "CHECKED", 0));
    }

    @Test
    @DisplayName("本人はJST出荷日の14日後終了まで受付、期限超過は本人確認済み代理のみ")
    void enforcesCustomerReturnWindow() {
        // Given
        Instant shippedAt = Instant.parse("2026-12-01T15:00:00Z");
        Instant deadline = Instant.parse("2026-12-16T14:59:59Z");
        UUID orderId = UUID.fromString("018f3b70-43a6-7000-8000-000000000002");
        OrderLine orderLine = new OrderLine(orderId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "分類", "商品", 3, 100, PriceType.INCLUSIVE, UUID.randomUUID(),
                1000, true, true, "rule-v1", 300, 0, 0, 300);
        Order accepted = Order.accept(orderId, "DEMO", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                300, 300, 0, 0, 0, "rule-v1", UUID.randomUUID(), UUID.randomUUID(), null,
                shippedAt.minusSeconds(1), List.of(orderLine));
        Order shipped = accepted.prepareShipment(0).beginShipment(1).confirmShipment(2);
        List<OrderReturnLine> lines = requested().lines();
        // When・Then
        Assertions.assertThat(OrderReturn.request(RETURN_ID, shipped, SHIPMENT_ID, shippedAt, deadline,
                "理由", ReturnRequesterKind.CUSTOMER, null, lines).state()).isEqualTo(ReturnStatus.REQUESTED);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> OrderReturn.request(RETURN_ID, shipped,
                SHIPMENT_ID, shippedAt, deadline.plusSeconds(1), "理由", ReturnRequesterKind.CUSTOMER, null, lines));
        Assertions.assertThat(OrderReturn.request(RETURN_ID, shipped, SHIPMENT_ID, shippedAt, deadline.plusSeconds(1),
                "理由", ReturnRequesterKind.STAFF, "case", lines).verifiedCaseId()).isEqualTo("case");
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> OrderReturn.request(RETURN_ID, shipped,
                SHIPMENT_ID, shippedAt, deadline, "理由", ReturnRequesterKind.STAFF, null, lines));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> OrderReturn.request(RETURN_ID, accepted,
                SHIPMENT_ID, shippedAt, deadline, "理由", ReturnRequesterKind.CUSTOMER, null, lines));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> OrderReturn.request(RETURN_ID, shipped,
                UUID.randomUUID(), shippedAt, deadline, "理由", ReturnRequesterKind.CUSTOMER, null, lines));
    }

    @Test
    @DisplayName("金融開始は確定元明細から配賦し任意の配賦済み明細を受け付けない")
    void refundDerivesAllocationFromOriginalSource() {
        // Given
        OrderReturn approved = requested().inspect(List.of(inspection(1, 1)), "staff", REQUESTED_AT, "CHECKED", 0);
        ReturnAllocation original = new ReturnAllocation(300, 3, 297, 27, 270, 3, 3);
        ReturnAllocation remaining = original.provisionalAllocationForUnits(3, 1, 2);
        ReturnAllocationSource source = new ReturnAllocationSource(SHIPMENT_ID, ORIGINAL_LINE_ID, 3, 1, original, remaining);
        // When
        OrderReturnLine line = approved.beginRefund(List.of(source), 1).lines().getFirst();
        // Then
        Assertions.assertThat(line.firstUnitOrdinal()).isEqualTo(2L);
        OrderReturnLine forged = new OrderReturnLine(line.returnId(), line.lineId(), line.originalShipmentId(),
                line.originalLineId(), line.requestedQuantity(), line.approvedQuantity(), line.resellableQuantity(),
                line.inspectionReason(), original, 1L);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new OrderReturn(approved.id(),
                approved.orderId(), approved.memberId(), ReturnStatus.APPROVED, approved.requestedAt(),
                approved.reason(), approved.requesterKind(), approved.verifiedCaseId(), approved.inspectedBy(),
                approved.decidedAt(), approved.decisionReason(), approved.version(), List.of(forged)));
        Assertions.assertThat(line.allocation()).isEqualTo(new ReturnAllocation(100, 1, 99, 9, 90, 1, 1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> approved.beginRefund(List.of(
                new ReturnAllocationSource(UUID.randomUUID(), ORIGINAL_LINE_ID, 3, 1, original, remaining)), 1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> approved.beginRefund(List.of(
                new ReturnAllocationSource(SHIPMENT_ID, UUID.randomUUID(), 3, 1, original, remaining)), 1));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ReturnAllocationSource(
                SHIPMENT_ID, ORIGINAL_LINE_ID, 3, 1, original, original));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ReturnAllocationSource(
                SHIPMENT_ID, ORIGINAL_LINE_ID, 3, 1, original, new ReturnAllocation(0, 0, 0, 0, 0, 0, 0)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ReturnAllocationSource(
                SHIPMENT_ID, ORIGINAL_LINE_ID, 3, 3, original, remaining));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ReturnAllocationSource(
                SHIPMENT_ID, ORIGINAL_LINE_ID, 3, 1, original, new ReturnAllocation(200, 2, 198, 17, 181, 2, 2)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ReturnAllocationSource(
                SHIPMENT_ID, ORIGINAL_LINE_ID, 3, 1, original, new ReturnAllocation(200, 2, 198, 18, 180, 2, 1)));
    }

    private InspectedOrderReturnLine inspection(long approved, long resellable) {
        return new InspectedOrderReturnLine(ORIGINAL_LINE_ID, approved, approved, resellable, "CHECKED");
    }

    private OrderReturn requested() {
        OrderReturnLine line = OrderReturnLine.request(RETURN_ID, UUID.randomUUID(), SHIPMENT_ID, ORIGINAL_LINE_ID, 3,
                new ReturnQuantityAvailability(3, 0, 0));
        return new OrderReturn(RETURN_ID, UUID.randomUUID(), UUID.randomUUID(), ReturnStatus.REQUESTED, REQUESTED_AT,
                "返品理由", ReturnRequesterKind.CUSTOMER, null, null, null, null, 0, List.of(line));
    }
}
