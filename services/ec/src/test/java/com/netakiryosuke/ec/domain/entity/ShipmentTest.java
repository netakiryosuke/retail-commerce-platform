package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.service.ShipmentSettlementDomainService;
import com.netakiryosuke.ec.domain.service.ShipmentTaxDomainService;
import com.netakiryosuke.ec.domain.valueobject.ShipmentState;
import com.netakiryosuke.ec.domain.valueobject.ShipmentLineTax;
import com.netakiryosuke.ec.domain.valueobject.ShipmentEarnRule;
import com.netakiryosuke.ec.domain.valueobject.ShipmentTaxableLine;
import com.netakiryosuke.ec.test.support.ShipmentFixtures;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShipmentTest {
    private final ShipmentSettlementDomainService settlement =
            new ShipmentSettlementDomainService(new ShipmentTaxDomainService());

    @Test
    @DisplayName("請求額を変えずに決済済みと出荷確定を区別する")
    void confirmsCapturedShipment() {
        // Given
        Order order = ShipmentFixtures.order(108, 0, 0);
        Shipment pending = Shipment.start(ShipmentFixtures.id(20), order, "staff");
        List<ShipmentLine> lines = settlement.settle(pending.id(), order, Map.of(order.lines().getFirst().lineId(),
                new ShipmentTaxableLine(ShipmentFixtures.id(21), 108, 100)), null, "rule", 100, 1);
        // When
        Shipment captured = pending.markCaptured(order, ShipmentFixtures.id(22), 108, 0);
        Shipment confirmed = captured.confirm(order, ShipmentFixtures.id(23), order.acceptedAt(),
                LocalDate.of(2027, 1, 1), lines, new ShipmentEarnRule("rule", 100, 1), 1);
        // Then
        Assertions.assertThat(captured.state()).isEqualTo(ShipmentState.CAPTURED);
        Assertions.assertThat(captured.lines()).isEmpty();
        Assertions.assertThat(confirmed.state()).isEqualTo(ShipmentState.CONFIRMED);
        Assertions.assertThat(confirmed.chargeAmount()).isEqualTo(108);
        Assertions.assertThat(confirmed.taxAmount()).isEqualTo(1);
        Assertions.assertThat(confirmed.netAmount()).isEqualTo(107);
        Assertions.assertThat(confirmed.earnedPoints()).isEqualTo(1);
        Assertions.assertThat(confirmed.version()).isEqualTo(2);
    }

    @Test
    @DisplayName("全額ポイントは架空captureなしで出荷できる")
    void confirmsZeroCharge() {
        // Given
        Order order = ShipmentFixtures.order(100, 100, 0);
        Shipment pending = Shipment.start(ShipmentFixtures.id(20), order, "staff");
        List<ShipmentLine> lines = settlement.settle(pending.id(), order, Map.of(order.lines().getFirst().lineId(),
                new ShipmentTaxableLine(ShipmentFixtures.id(21), 0, 800)), null, "rule", 100, 1);
        // When
        Shipment confirmed = pending.confirm(order, ShipmentFixtures.id(23), order.acceptedAt(),
                LocalDate.of(2027, 1, 1), lines, new ShipmentEarnRule("rule", 100, 1), 0);
        // Then
        Assertions.assertThat(confirmed.captureId()).isNull();
        Assertions.assertThat(confirmed.earnedPoints()).isZero();
        Assertions.assertThat(confirmed.discountAmount()).isEqualTo(100);
    }

    @Test
    @DisplayName("未決済・異なる請求額と版・決済注意状態の確定を拒否する")
    void rejectsUnconfirmedPayment() {
        // Given
        Order order = ShipmentFixtures.order(108, 0, 0);
        Shipment pending = Shipment.start(ShipmentFixtures.id(20), order, "staff");
        List<ShipmentLine> lines = settlement.settle(pending.id(), order, Map.of(order.lines().getFirst().lineId(),
                new ShipmentTaxableLine(ShipmentFixtures.id(21), 108, 100)), null, "rule", 100, 1);
        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> pending.markCaptured(order,
                ShipmentFixtures.id(22), 107, 0));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> pending.markCaptured(order,
                ShipmentFixtures.id(22), 108, 1));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> pending.confirm(order,
                ShipmentFixtures.id(23), order.acceptedAt(), LocalDate.of(2027, 1, 1), lines, new ShipmentEarnRule("rule", 100, 1), 0));
        Shipment attention = pending.markPaymentAttention(0);
        Assertions.assertThatIllegalStateException().isThrownBy(() -> attention.confirm(order,
                ShipmentFixtures.id(23), order.acceptedAt(), LocalDate.of(2027, 1, 1), lines, new ShipmentEarnRule("rule", 100, 1), 1));
    }

    @Test
    @DisplayName("一明細で許容される切上げでも税率別の確定税と一致しなければ拒否する")
    void rejectsTaxOverallocation() {
        // Given
        Order order = ShipmentFixtures.order(108, 0, 0);
        Shipment pending = Shipment.start(ShipmentFixtures.id(20), order, "staff");
        Shipment captured = pending.markCaptured(order, ShipmentFixtures.id(22), 108, 0);
        ShipmentLine line = new ShipmentLine(pending.id(), order.lines().getFirst(),
                new ShipmentLineTax(new ShipmentTaxableLine(ShipmentFixtures.id(21), 108, 100), 2), 1);
        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> captured.confirm(order,
                ShipmentFixtures.id(23), order.acceptedAt(), LocalDate.of(2027, 1, 1), List.of(line), new ShipmentEarnRule("rule", 100, 1), 1));
    }

    @Test
    @DisplayName("採用版の付与ルールと異なる付与数を拒否する")
    void rejectsForgedEarnedPoints() {
        // Given
        Order order = ShipmentFixtures.order(108, 0, 0);
        Shipment pending = Shipment.start(ShipmentFixtures.id(20), order, "staff");
        Shipment captured = pending.markCaptured(order, ShipmentFixtures.id(22), 108, 0);
        ShipmentLine line = new ShipmentLine(pending.id(), order.lines().getFirst(),
                new ShipmentLineTax(new ShipmentTaxableLine(ShipmentFixtures.id(21), 108, 100), 1), 2);
        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> captured.confirm(order,
                ShipmentFixtures.id(23), order.acceptedAt(), LocalDate.of(2027, 1, 1),
                List.of(line), new ShipmentEarnRule("rule", 100, 1), 1));
    }

    @Test
    @DisplayName("確定直接呼出しでも元注文行IDの再利用とUUIDv4を拒否する")
    void rejectsNonIndependentNewLineIds() {
        // Given
        Order order = ShipmentFixtures.order(108, 0, 0);
        Shipment pending = Shipment.start(ShipmentFixtures.id(20), order, "staff");
        Shipment captured = pending.markCaptured(order, ShipmentFixtures.id(22), 108, 0);
        OrderLine source = order.lines().getFirst();
        // When
        // Then
        for (UUID lineId : List.of(source.lineId(), UUID.randomUUID())) {
            ShipmentLine line = new ShipmentLine(pending.id(), source,
                    new ShipmentLineTax(new ShipmentTaxableLine(lineId, 108, 100), 1), 1);
            Assertions.assertThatIllegalArgumentException().isThrownBy(() -> captured.confirm(order,
                    ShipmentFixtures.id(23), order.acceptedAt(), LocalDate.of(2027, 1, 1), List.of(line),
                    new ShipmentEarnRule("rule", 100, 1), 1));
        }
    }

    @Test
    @DisplayName("履歴復元では既存UUIDv4の出荷行IDを再発行しない")
    void restoresLegacyLineId() {
        // Given
        Order order = ShipmentFixtures.order(108, 0, 0);
        UUID legacyId = UUID.randomUUID();
        ShipmentLine line = new ShipmentLine(ShipmentFixtures.id(20), order.lines().getFirst(),
                new ShipmentLineTax(new ShipmentTaxableLine(legacyId, 108, 100), 1), 1);
        // When
        Shipment restored = new Shipment(ShipmentFixtures.id(20), order.id(), ShipmentState.CONFIRMED,
                ShipmentFixtures.id(22), ShipmentFixtures.id(23), "staff", "rule", order.acceptedAt(),
                LocalDate.of(2027, 1, 1), 2, List.of(line));
        // Then
        Assertions.assertThat(restored.lines().getFirst().lineId()).isEqualTo(legacyId);
    }
}
