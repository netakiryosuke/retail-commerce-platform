package com.netakiryosuke.core.domain.entity;

import com.netakiryosuke.core.domain.valueobject.CostSnapshot;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import com.netakiryosuke.core.domain.shared.SalesNumbers;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SaleDocumentTest {
    @Test
    @DisplayName("共通イベントfixtureと同じ商品・送料の金額で売上計上し元原価版と業務日を保持する")
    void postsShipmentSnapshot() {
        // Given
        SaleLine product = new SaleLine(SalesLedgerFixture.id(1), SalesLedgerFixture.PRODUCT_LINE_ID, SaleLineType.PRODUCT, SalesLedgerFixture.PRODUCT, 1,
                new LedgerAmounts(1080, 80, 926, 74, 1000), 80, 9, 800, SalesLedgerFixture.COST);
        SaleLine shipping = new SaleLine(SalesLedgerFixture.id(2), SalesLedgerFixture.SHIPPING_LINE_ID, SaleLineType.SHIPPING, null, 1,
                new LedgerAmounts(300, 0, 273, 27, 300), 0, 0, 1000, null);
        LedgerAmounts totals = new LedgerAmounts(1380, 80, 1199, 101, 1300);

        // When
        SaleDocument posted = SaleDocument.post(SalesLedgerFixture.id(3), SalesLedgerFixture.ORDER_ID, SalesLedgerFixture.SHIPMENT_ID, SalesLedgerFixture.SHIPMENT_EVENT_ID,
                SalesLedgerFixture.SALE_TIME, totals, List.of(product, shipping));

        // Then
        Assertions.assertThat(posted.orderId()).isEqualTo(SalesLedgerFixture.ORDER_ID);
        Assertions.assertThat(posted.sourceShipmentId()).isEqualTo(SalesLedgerFixture.SHIPMENT_ID);
        Assertions.assertThat(posted.lines().getFirst().cost().costVersionId()).isEqualTo(SalesLedgerFixture.COST_ID);
        Assertions.assertThat(posted.lines().getFirst().cost().costVersion()).isEqualTo(7);
        Assertions.assertThat(posted.costAmount()).isEqualTo(600);
        Assertions.assertThat(posted.earnedPoints()).isEqualTo(9);
        Assertions.assertThat(posted.postingTime().businessDate()).isEqualTo(LocalDate.of(2026, 12, 30));
        Assertions.assertThat(posted.amounts().chargeAmount()).isEqualTo(1300);
    }

    @Test
    @DisplayName("売上伝票の明細合計と伝票金額が不一致なら復元を拒否する")
    void rejectsInconsistentTotals() {
        // Given
        LedgerAmounts amounts = new LedgerAmounts(100, 0, 90, 10, 100);
        SaleDocument original = SalesLedgerFixture.twoUnits();

        // When・Then
        Assertions.assertThatThrownBy(() -> new SaleDocument(SalesLedgerFixture.id(2), SalesLedgerFixture.ORDER_ID,
                SalesLedgerFixture.SHIPMENT_ID, SalesLedgerFixture.SHIPMENT_EVENT_ID, SalesLedgerFixture.SALE_TIME,
                amounts, original.lines())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("一出荷に異なるIDの送料明細が複数あれば合計が一致しても拒否する")
    void rejectsMultipleShippingLines() {
        // Given
        SaleDocument original = SalesLedgerFixture.twoUnits();
        LedgerAmounts firstAmount = new LedgerAmounts(100, 0, 100, 0, 100);
        LedgerAmounts secondAmount = new LedgerAmounts(200, 0, 200, 0, 200);
        SaleLine first = new SaleLine(SalesLedgerFixture.id(10), SalesLedgerFixture.id(30),
                SaleLineType.SHIPPING, null, 1, firstAmount, 0, 0, 0, null);
        SaleLine second = new SaleLine(SalesLedgerFixture.id(11), SalesLedgerFixture.id(31),
                SaleLineType.SHIPPING, null, 1, secondAmount, 0, 0, 0, null);
        List<SaleLine> lines = new ArrayList<>(original.lines());
        lines.add(first);
        lines.add(second);
        LedgerAmounts totals = original.amounts().plus(firstAmount).plus(secondAmount);

        // When・Then
        Assertions.assertThatThrownBy(() -> new SaleDocument(SalesLedgerFixture.id(40), original.orderId(),
                original.sourceShipmentId(), original.eventId(), original.postingTime(), totals, lines))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Duplicate shipping line");
        Assertions.assertThatThrownBy(() -> SaleDocument.post(SalesLedgerFixture.id(40), original.orderId(),
                original.sourceShipmentId(), original.eventId(), original.postingTime(), totals, lines))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Duplicate shipping line");
    }

    @Test
    @DisplayName("伝票明細の集計が安全整数範囲を超える場合は拒否する")
    void rejectsTotalOverflow() {
        // Given
        LedgerAmounts maximum = new LedgerAmounts(SalesNumbers.MAX, 0, SalesNumbers.MAX, 0, SalesNumbers.MAX);
        CostSnapshot maximumCost = new CostSnapshot(SalesLedgerFixture.COST_ID, 0, SalesNumbers.MAX);
        SaleLine first = new SaleLine(SalesLedgerFixture.id(1), SalesLedgerFixture.PRODUCT_LINE_ID,
                SaleLineType.PRODUCT, SalesLedgerFixture.PRODUCT, 1, maximum, 0, 0, 0, maximumCost);
        SaleLine second = new SaleLine(SalesLedgerFixture.id(2), SalesLedgerFixture.SHIPPING_LINE_ID,
                SaleLineType.SHIPPING, null, 1, new LedgerAmounts(1, 0, 1, 0, 1), 0, 0, 0, null);

        // When・Then
        Assertions.assertThatThrownBy(() -> new SaleDocument(SalesLedgerFixture.id(3), SalesLedgerFixture.ORDER_ID,
                SalesLedgerFixture.SHIPMENT_ID, SalesLedgerFixture.SHIPMENT_EVENT_ID, SalesLedgerFixture.SALE_TIME,
                maximum, List.of(first, second))).isInstanceOf(ArithmeticException.class);
    }

    @Test
    @DisplayName("既存IDを復元時に保持し新規採番のUUIDv7を要求する")
    void preservesIdentity() {
        // Given
        SaleDocument original = SalesLedgerFixture.twoUnits();
        UUID oldId = UUID.fromString("11111111-1111-4111-8111-111111111111");

        // When・Then
        Assertions.assertThat(new SaleDocument(oldId, SalesLedgerFixture.ORDER_ID, SalesLedgerFixture.SHIPMENT_ID,
                SalesLedgerFixture.SHIPMENT_EVENT_ID, SalesLedgerFixture.SALE_TIME, original.amounts(),
                original.lines()).id()).isEqualTo(oldId);
        Assertions.assertThatThrownBy(() -> SaleDocument.post(oldId, SalesLedgerFixture.ORDER_ID,
                SalesLedgerFixture.SHIPMENT_ID, SalesLedgerFixture.SHIPMENT_EVENT_ID, SalesLedgerFixture.SALE_TIME,
                original.amounts(), original.lines())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("売上伝票の明細集合は外部から書き換えられない")
    void preservesImmutableLines() {
        // Given
        SaleDocument original = SalesLedgerFixture.twoUnits();
        List<SaleLine> lines = new ArrayList<>(original.lines());

        // When
        SaleDocument restored = new SaleDocument(SalesLedgerFixture.id(2), SalesLedgerFixture.ORDER_ID,
                SalesLedgerFixture.SHIPMENT_ID, SalesLedgerFixture.SHIPMENT_EVENT_ID, SalesLedgerFixture.SALE_TIME,
                original.amounts(), lines);
        lines.clear();

        // Then
        Assertions.assertThat(restored.lines()).hasSize(1);
        Assertions.assertThatThrownBy(() -> restored.lines().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
