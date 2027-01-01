package com.netakiryosuke.core.domain.entity;

import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReturnDocumentTest {
    @Test
    @DisplayName("返品赤伝を分離し再販不可損失のみ別計上、元伝票・元原価を変更しない")
    void postsPartialReturns() {
        // Given
        SaleDocument original = SalesLedgerFixture.twoUnits();
        SaleLine source = original.lines().getFirst();
        ReturnLine first = ReturnLine.reverse(SalesLedgerFixture.id(10), source, 1, 1,
                new LedgerAmounts(1100, 1, 999, 100, 1099), 1, 2);
        ReturnLine second = ReturnLine.reverse(SalesLedgerFixture.id(11), source, 1, 0,
                new LedgerAmounts(1100, 0, 1000, 100, 1100), 0, 1);

        // When
        ReturnDocument postedFirst = postReturn(original, SalesLedgerFixture.id(20), first, List.of());
        ReturnDocument postedSecond = postReturn(original, SalesLedgerFixture.id(21), second, List.of(postedFirst));

        // Then
        Assertions.assertThat(original.amounts().chargeAmount()).isEqualTo(2199);
        Assertions.assertThat(original.costAmount()).isEqualTo(1200);
        Assertions.assertThat(postedFirst.signedAmounts().chargeAmount()).isEqualTo(-1099);
        Assertions.assertThat(postedSecond.signedAmounts().chargeAmount()).isEqualTo(-1100);
        Assertions.assertThat(postedFirst.costAmount()).isEqualTo(-600);
        Assertions.assertThat(postedSecond.costAmount()).isEqualTo(-600);
        Assertions.assertThat(postedFirst.returnLoss()).isZero();
        Assertions.assertThat(postedSecond.returnLoss()).isEqualTo(600);
        Assertions.assertThat(postedFirst.lines().getFirst().signedQuantity()).isEqualTo(-1);
        Assertions.assertThat(postedSecond.originalShipmentId()).isEqualTo(original.sourceShipmentId());
        Assertions.assertThat(postedSecond.earnedPointsRevoked()).isEqualTo(1);
    }

    @Test
    @DisplayName("累積返品の数量・元配賦額・順序付きポイント・二重計上を拒否する")
    void rejectsCumulativeConflicts() {
        // Given
        SaleDocument original = SalesLedgerFixture.twoUnits();
        SaleLine source = original.lines().getFirst();
        ReturnLine first = ReturnLine.reverse(SalesLedgerFixture.id(10), source, 1, 1,
                new LedgerAmounts(1100, 1, 999, 100, 1099), 1, 2);
        ReturnDocument posted = postReturn(original, SalesLedgerFixture.id(20), first, List.of());
        ReturnLine overRefund = ReturnLine.reverse(SalesLedgerFixture.id(11), source, 1, 0,
                new LedgerAmounts(1101, 0, 1001, 100, 1101), 0, 1);
        ReturnLine underRefund = ReturnLine.reverse(SalesLedgerFixture.id(12), source, 1, 0,
                new LedgerAmounts(1099, 0, 999, 100, 1099), 0, 1);
        ReturnLine wrongPoints = ReturnLine.reverse(SalesLedgerFixture.id(13), source, 1, 0,
                new LedgerAmounts(1100, 0, 1000, 100, 1100), 0, 2);
        ReturnLine second = ReturnLine.reverse(SalesLedgerFixture.id(14), source, 1, 0,
                new LedgerAmounts(1100, 0, 1000, 100, 1100), 0, 1);
        ReturnDocument postedSecond = postReturn(original, SalesLedgerFixture.id(21), second, List.of(posted));

        // When・Then
        Assertions.assertThatThrownBy(() -> postReturn(original, SalesLedgerFixture.id(30), overRefund, List.of(posted)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> postReturn(original, SalesLedgerFixture.id(31), underRefund, List.of(posted)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> postReturn(original, SalesLedgerFixture.id(32), wrongPoints, List.of(posted)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> postReturn(original, SalesLedgerFixture.id(20), first, List.of(posted)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> postReturn(original, SalesLedgerFixture.id(33), second, List.of(posted, postedSecond)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("赤伝は一つの送料明細を復元でき、異なるIDの複数送料は合計一致でも拒否する")
    void rejectsMultipleShippingLinesDuringConstruction() {
        // Given
        SaleDocument productSale = SalesLedgerFixture.twoUnits();
        LedgerAmounts shippingAmount = new LedgerAmounts(100, 0, 100, 0, 100);
        SaleLine shipping = new SaleLine(SalesLedgerFixture.id(10), SalesLedgerFixture.SHIPPING_LINE_ID,
                SaleLineType.SHIPPING, null, 1, shippingAmount, 0, 0, 0, null);
        SaleDocument original = SaleDocument.post(productSale.id(), productSale.orderId(),
                productSale.sourceShipmentId(), productSale.eventId(), productSale.postingTime(),
                productSale.amounts().plus(shippingAmount), List.of(productSale.lines().getFirst(), shipping));
        ReturnLine first = ReturnLine.reverse(SalesLedgerFixture.id(20), shipping, 1, 0, shippingAmount, 0, 0);
        ReturnLine second = new ReturnLine(SalesLedgerFixture.id(21), SalesLedgerFixture.id(11),
                SalesLedgerFixture.id(12), SaleLineType.SHIPPING, -1, 0,
                shippingAmount.reverse(), 0, 0, 0, 0, 0);
        ReturnDocument posted = postReturn(original, SalesLedgerFixture.id(30), first, List.of());
        LedgerAmounts totals = first.signedAmounts().plus(second.signedAmounts());

        // When
        ReturnDocument restored = new ReturnDocument(posted.id(), posted.saleDocumentId(), posted.orderId(),
                posted.originalShipmentId(), posted.sourceReturnId(), posted.eventId(), posted.postingTime(),
                posted.signedAmounts(), posted.lines());

        // Then
        Assertions.assertThat(restored).isEqualTo(posted);
        Assertions.assertThatThrownBy(() -> new ReturnDocument(
                posted.id(), posted.saleDocumentId(), posted.orderId(), posted.originalShipmentId(),
                posted.sourceReturnId(), posted.eventId(), posted.postingTime(), totals, List.of(first, second)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Duplicate shipping line");
        Assertions.assertThatThrownBy(() -> ReturnDocument.post(
                posted.id(), posted.saleDocumentId(), posted.orderId(), posted.originalShipmentId(),
                posted.sourceReturnId(), posted.eventId(), posted.postingTime(), totals, List.of(first, second),
                original, List.of())).isInstanceOf(IllegalArgumentException.class).hasMessage("Duplicate shipping line");
    }

    @Test
    @DisplayName("元受注明細・出荷ID・税率・原価版不一致の返品を拒否する")
    void rejectsUnmatchedOriginal() {
        // Given
        SaleDocument original = SalesLedgerFixture.twoUnits();
        SaleLine source = original.lines().getFirst();
        LedgerAmounts refund = new LedgerAmounts(1100, 1, 999, 100, 1099);
        ReturnLine first = ReturnLine.reverse(SalesLedgerFixture.id(10), source, 1, 0, refund, 1, 2);
        ReturnLine wrongCost = new ReturnLine(SalesLedgerFixture.id(11), source.id(), source.sourceLineId(), SaleLineType.PRODUCT,
                -1, 0, refund.reverse(), -500, 1, 2, 1000, 500);
        ReturnLine wrongRate = new ReturnLine(SalesLedgerFixture.id(12), source.id(), source.sourceLineId(), SaleLineType.PRODUCT,
                -1, 0, refund.reverse(), -600, 1, 2, 800, 600);
        ReturnLine wrongSource = new ReturnLine(SalesLedgerFixture.id(13), source.id(), SalesLedgerFixture.id(99), SaleLineType.PRODUCT,
                -1, 0, refund.reverse(), -600, 1, 2, 1000, 600);

        // When・Then
        Assertions.assertThatThrownBy(() -> postReturn(original, SalesLedgerFixture.id(20), wrongCost, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> postReturn(original, SalesLedgerFixture.id(21), wrongRate, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> postReturn(original, SalesLedgerFixture.id(22), wrongSource, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> ReturnDocument.post(SalesLedgerFixture.id(23), original.id(), SalesLedgerFixture.ORDER_ID, SalesLedgerFixture.id(99), SalesLedgerFixture.id(24),
                SalesLedgerFixture.id(25), SalesLedgerFixture.RETURN_TIME, first.signedAmounts(), List.of(first), original, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("返品伝票の明細と照合対象を呼び出し側の変更から保護する")
    void preservesImmutablePostingDuringValidation() {
        // Given
        SaleDocument original = SalesLedgerFixture.twoUnits();
        SaleLine source = original.lines().getFirst();
        ReturnLine first = ReturnLine.reverse(SalesLedgerFixture.id(10), source, 1, 1,
                new LedgerAmounts(1100, 1, 999, 100, 1099), 1, 2);
        ReturnDocument postedFirst = postReturn(original, SalesLedgerFixture.id(20), first, List.of());
        ReturnLine second = ReturnLine.reverse(SalesLedgerFixture.id(11), source, 1, 0,
                new LedgerAmounts(1100, 0, 1000, 100, 1100), 0, 1);
        List<ReturnLine> lines = new ArrayList<>(List.of(second));
        List<ReturnDocument> previousReturns = new ArrayList<>(List.of(postedFirst));

        // When
        ReturnDocument postedSecond = ReturnDocument.post(SalesLedgerFixture.id(21), original.id(),
                original.orderId(), original.sourceShipmentId(), SalesLedgerFixture.id(121),
                SalesLedgerFixture.id(221), SalesLedgerFixture.RETURN_TIME, second.signedAmounts(),
                lines, original, previousReturns);
        lines.clear();
        postedSecond.validateAgainst(original, previousReturns);
        Throwable mutation = Assertions.catchThrowable(() -> postedSecond.lines().clear());

        // Then
        Assertions.assertThat(postedSecond.lines()).containsExactly(second);
        Assertions.assertThat(mutation).isInstanceOf(UnsupportedOperationException.class);
        Assertions.assertThat(previousReturns).containsExactly(postedFirst);
        Assertions.assertThat(postedFirst.lines()).containsExactly(first);
        Assertions.assertThat(original).isEqualTo(SalesLedgerFixture.twoUnits());
    }

    private static ReturnDocument postReturn(SaleDocument original, UUID id, ReturnLine line,
            List<ReturnDocument> previous) {
        UUID externalReturnId = new UUID(id.getMostSignificantBits(), id.getLeastSignificantBits() + 100);
        UUID eventId = new UUID(id.getMostSignificantBits(), id.getLeastSignificantBits() + 200);
        return ReturnDocument.post(id, original.id(), original.orderId(), original.sourceShipmentId(),
                externalReturnId, eventId, SalesLedgerFixture.RETURN_TIME, line.signedAmounts(), List.of(line), original, previous);
    }
}
