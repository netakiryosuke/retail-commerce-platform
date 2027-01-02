package com.netakiryosuke.core.domain.event;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import com.netakiryosuke.core.domain.valueobject.BusinessKey;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.PayloadHash;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShipmentEventTest {
    private final UUID eventId = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private final UUID orderId = UUID.fromString("018f0000-0000-7000-8000-000000000001");
    private final UUID memberId = UUID.fromString("018f0000-0000-7000-8000-000000000002");
    private final UUID shipmentId = UUID.fromString("018f0000-0000-7000-8000-000000000004");
    private final UUID reservationId = UUID.fromString("55555555-5555-4555-8555-555555555555");
    private final BusinessKey businessKey = new BusinessKey("ordershipped:018f0000-0000-7000-8000-000000000001");
    private final ProductSnapshot product = new ProductSnapshot(UUID.fromString("66666666-6666-4666-8666-666666666666"),
            UUID.fromString("77777777-7777-4777-8777-777777777777"), "サンプル食品", "食品");
    private final PayloadHash hash = new PayloadHash(new byte[32]);
    private final ShipmentEventLine productLine = new ShipmentEventLine(
            UUID.fromString("018f0000-0000-7000-8000-000000000006"), SaleLineType.PRODUCT, product, 1,
            new LedgerAmounts(1080, 80, 926, 74, 1000), 80, 9, 800);
    private final ShipmentEventLine shippingLine = new ShipmentEventLine(
            UUID.fromString("018f0000-0000-7000-8000-000000000007"), SaleLineType.SHIPPING, null, 1,
            new LedgerAmounts(300, 0, 273, 27, 300), 0, 0, 1000);
    private final LedgerAmounts totals = new LedgerAmounts(1380, 80, 1199, 101, 1300);

    @Test
    @DisplayName("既存出荷正例のUUIDv4・不透明業務キー・原価なし明細・証跡を保持する")
    void acceptsExistingShipment() {
        // Given
        List<ShipmentEventLine> lines = new ArrayList<>(List.of(productLine, shippingLine));
        // When
        ShipmentEvent event = event(2, reservationId, totals, 9, lines);
        lines.clear();
        // Then
        Assertions.assertThat(event.eventId()).isEqualTo(eventId);
        Assertions.assertThat(event.businessKey()).isEqualTo(businessKey);
        Assertions.assertThat(event.payloadHash()).isEqualTo(hash);
        Assertions.assertThat(event.shipmentId()).isEqualTo(shipmentId);
        Assertions.assertThat(event.lines()).containsExactly(productLine, shippingLine);
        Assertions.assertThatThrownBy(() -> event.lines().clear()).isInstanceOf(UnsupportedOperationException.class);
        Assertions.assertThat(event.toString()).isEqualTo("ShipmentEvent[redacted]");
    }

    @Test
    @DisplayName("0pt出荷は予約なしで受理され、使用ポイントと予約の不整合は拒否する")
    void validatesReservation() {
        // Given
        ShipmentEventLine zeroPointsLine = new ShipmentEventLine(productLine.lineId(), SaleLineType.PRODUCT,
                product, 1, new LedgerAmounts(1080, 0, 1000, 80, 1080), 0, 10, 800);
        LedgerAmounts zeroPointsTotals = new LedgerAmounts(1380, 0, 1273, 107, 1380);
        List<ShipmentEventLine> lines = List.of(zeroPointsLine, shippingLine);
        // When・Then
        Assertions.assertThat(event(2, null, zeroPointsTotals, 10, lines).pointReservationId()).isNull();
        Assertions.assertThatThrownBy(() -> event(2, reservationId, zeroPointsTotals, 10, lines))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> event(2, null, totals, 9, List.of(productLine, shippingLine)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("異なるsequence・合計不一致・空の明細を拒否する")
    void rejectsInconsistentShipment() {
        // Given
        List<ShipmentEventLine> lines = List.of(productLine, shippingLine);
        // When・Then
        Assertions.assertThatThrownBy(() -> event(3, reservationId, totals, 9, lines))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> event(2, reservationId, totals, 8, lines))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> event(2, reservationId, productLine.amounts(), 9, lines))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> event(2, reservationId, totals, 9, List.of()))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("元明細ID重複と別IDの送料重複を拒否する")
    void rejectsDuplicateLines() {
        // Given
        ShipmentEventLine otherShipping = new ShipmentEventLine(UUID.randomUUID(), SaleLineType.SHIPPING,
                null, 1, shippingLine.amounts(), 0, 0, 1000);
        // When・Then
        Assertions.assertThatThrownBy(() -> event(2, reservationId, productLine.amounts().plus(productLine.amounts()),
                18, List.of(productLine, productLine))).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> event(2, reservationId, totals.plus(shippingLine.amounts()),
                9, List.of(productLine, shippingLine, otherShipping))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("明細合算で安全整数上限を超える金額または付与を成功扱いにしない")
    void rejectsOverflow() {
        // Given
        LedgerAmounts maximum = new LedgerAmounts(SalesNumbers.MAX, 0, SalesNumbers.MAX, 0, SalesNumbers.MAX);
        ShipmentEventLine maximumLine = new ShipmentEventLine(UUID.randomUUID(), SaleLineType.PRODUCT,
                product, 1, maximum, 0, 0, 0);
        ShipmentEventLine maximumEarned = new ShipmentEventLine(UUID.randomUUID(), SaleLineType.PRODUCT,
                product, 1, LedgerAmounts.zero(), 0, SalesNumbers.MAX, 0);
        ShipmentEventLine oneEarned = new ShipmentEventLine(UUID.randomUUID(), SaleLineType.PRODUCT,
                product, 1, LedgerAmounts.zero(), 0, 1, 0);
        // When・Then
        Assertions.assertThatThrownBy(() -> event(2, null, maximum, 0, List.of(maximumLine, shippingLine)))
                .isInstanceOf(ArithmeticException.class);
        Assertions.assertThatThrownBy(() -> event(2, null, LedgerAmounts.zero(), SalesNumbers.MAX,
                List.of(maximumEarned, oneEarned))).isInstanceOf(ArithmeticException.class);
    }

    private ShipmentEvent event(long sequence, UUID pointReservationId, LedgerAmounts amounts, long earnedPoints,
            List<ShipmentEventLine> lines) {
        return new ShipmentEvent(eventId, orderId, memberId, sequence, Instant.parse("2026-12-30T10:00:00Z"),
                businessKey, "correlation-example-001", hash, shipmentId, pointReservationId, amounts, earnedPoints,
                "2026-v1", lines);
    }
}
