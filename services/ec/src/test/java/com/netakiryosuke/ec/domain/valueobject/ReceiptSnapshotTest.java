package com.netakiryosuke.ec.domain.valueobject;

import com.netakiryosuke.ec.domain.entity.Order;
import com.netakiryosuke.ec.domain.entity.Shipment;
import com.netakiryosuke.ec.domain.entity.ShipmentLine;
import com.netakiryosuke.ec.test.support.ShipmentFixtures;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReceiptSnapshotTest {
    @Test
    @DisplayName("未出荷の注文からは領収書を作成できない")
    void rejectsPendingShipment() {
        // Given
        Order order = ShipmentFixtures.order(108, 0, 0);
        Shipment pending = Shipment.start(ShipmentFixtures.id(20), order, "staff");
        // When・Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> ReceiptSnapshot.fromShipment(
                pending, order.acceptedAt(), "デモ販売者", null, "template-v1", "font-v1"));
    }

    @Test
    @DisplayName("出荷確定時の税額と全額ポイント支払いを変更せず固定する")
    void freezesConfirmedZeroCharge() {
        // Given
        Order order = ShipmentFixtures.order(100, 100, 0);
        Shipment pending = Shipment.start(ShipmentFixtures.id(20), order, "staff");
        ShipmentLine line = new ShipmentLine(pending.id(), order.lines().getFirst(),
                new ShipmentLineTax(new ShipmentTaxableLine(ShipmentFixtures.id(21), 0, 100), 0), 0);
        Shipment confirmed = pending.confirm(order, ShipmentFixtures.id(22), order.acceptedAt(),
                LocalDate.of(2027, 1, 1), List.of(line), new ShipmentEarnRule("rule", 100, 1), 0);
        Instant issuedAt = order.acceptedAt().plusSeconds(60);
        // When
        ReceiptSnapshot snapshot = ReceiptSnapshot.fromShipment(confirmed, issuedAt,
                "デモ販売者", "購入者", "template-v1", "font-v1");
        // Then
        Assertions.assertThat(snapshot.orderId()).isEqualTo(order.id());
        Assertions.assertThat(snapshot.shipmentVersion()).isEqualTo(confirmed.version());
        Assertions.assertThat(snapshot.issuedAt()).isEqualTo(issuedAt);
        Assertions.assertThat(snapshot.lines()).containsExactly(line);
        Assertions.assertThat(snapshot.lines().getFirst().chargeAmount()).isZero();
        Assertions.assertThat(snapshot.lines().getFirst().discountAmount()).isEqualTo(100);
        Assertions.assertThat(snapshot.lines().getFirst().allocation().taxableLine().taxRateBps()).isEqualTo(100);
        Assertions.assertThat(snapshot.toString()).doesNotContain("購入者");
    }

    @Test
    @DisplayName("復元した明細リストを変更できず、他の出荷明細を拒否する")
    void rejectsMismatchedSourceAndCopiesLines() {
        // Given
        Order order = ShipmentFixtures.order(100, 100, 0);
        ShipmentLine line = new ShipmentLine(ShipmentFixtures.id(20), order.lines().getFirst(),
                new ShipmentLineTax(new ShipmentTaxableLine(ShipmentFixtures.id(21), 0, 100), 0), 0);
        List<ShipmentLine> lines = new ArrayList<>(List.of(line));
        // When
        ReceiptSnapshot snapshot = new ReceiptSnapshot(order.id(), line.shipmentId(), 1, order.acceptedAt(),
                LocalDate.of(2027, 1, 1), order.acceptedAt(), "デモ販売者", null,
                "template-v1", "font-v1", lines);
        lines.clear();
        // Then
        Assertions.assertThat(snapshot.lines()).containsExactly(line);
        Assertions.assertThatExceptionOfType(UnsupportedOperationException.class)
                .isThrownBy(() -> snapshot.lines().clear());
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ReceiptSnapshot(
                order.id(), ShipmentFixtures.id(22), 1, order.acceptedAt(), LocalDate.of(2027, 1, 1),
                order.acceptedAt(), "デモ販売者", null, "template-v1", "font-v1", List.of(line)));
    }
    @Test
    @DisplayName("復元時に税率別確定配賦と一致しない明細を拒否する")
    void rejectsOverallocatedTaxOnRestoration() {
        // Given
        Order order = ShipmentFixtures.order(100, 0, 0);
        ShipmentLine line = new ShipmentLine(ShipmentFixtures.id(20), order.lines().getFirst(),
                new ShipmentLineTax(new ShipmentTaxableLine(ShipmentFixtures.id(21), 100, 1000), 10), 0);
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ReceiptSnapshot(
                order.id(), line.shipmentId(), 2, order.acceptedAt(), LocalDate.of(2027, 1, 1),
                order.acceptedAt(), "デモ販売者", null, "template-v1", "font-v1", List.of(line)));
    }
}
