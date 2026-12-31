package com.netakiryosuke.core.domain.entity;

import com.netakiryosuke.core.domain.valueobject.BusinessKey;
import com.netakiryosuke.core.domain.valueobject.CostSnapshot;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.PostingTime;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import com.netakiryosuke.core.domain.valueobject.SalesNumbers;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SalesLedgerTest {
    private static final UUID ORDER_ID = UUID.fromString("018f0000-0000-7000-8000-000000000001");
    private static final UUID SHIPMENT_ID = UUID.fromString("018f0000-0000-7000-8000-000000000004");
    private static final UUID SHIPMENT_EVENT_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final UUID PRODUCT_LINE_ID = UUID.fromString("018f0000-0000-7000-8000-000000000006");
    private static final UUID SHIPPING_LINE_ID = UUID.fromString("018f0000-0000-7000-8000-000000000007");
    private static final UUID SKU_ID = UUID.fromString("66666666-6666-4666-8666-666666666666");
    private static final UUID CATEGORY_ID = UUID.fromString("77777777-7777-4777-8777-777777777777");
    private static final UUID COST_ID = UUID.fromString("88888888-8888-4888-8888-888888888888");
    private static final Instant OCCURRED = Instant.parse("2026-12-30T10:00:00Z");
    private static final Instant POSTED = Instant.parse("2026-12-31T00:00:00Z");
    private static final PostingTime SALE_TIME = PostingTime.recorded(OCCURRED, POSTED);
    private static final PostingTime RETURN_TIME = PostingTime.recorded(POSTED.plusSeconds(60), POSTED.plusSeconds(120));
    private static final ProductSnapshot PRODUCT = new ProductSnapshot(SKU_ID, CATEGORY_ID, "食品", "共通分類");
    private static final CostSnapshot COST = new CostSnapshot(COST_ID, 7, 600);

    @Test
    @DisplayName("共通イベントfixtureと同じ商品・送料の金額で売上計上し元原価版と業務日を保持する")
    void postsShipmentSnapshot() {
        // Given
        SaleLine product = new SaleLine(id(1), PRODUCT_LINE_ID, SaleLineType.PRODUCT, PRODUCT, 1,
                new LedgerAmounts(1080, 80, 926, 74, 1000), 80, 9, 800, COST);
        SaleLine shipping = new SaleLine(id(2), SHIPPING_LINE_ID, SaleLineType.SHIPPING, null, 1,
                new LedgerAmounts(300, 0, 273, 27, 300), 0, 0, 1000, null);
        LedgerAmounts totals = new LedgerAmounts(1380, 80, 1199, 101, 1300);

        // When
        SaleDocument posted = SaleDocument.post(id(3), ORDER_ID, SHIPMENT_ID, SHIPMENT_EVENT_ID,
                SALE_TIME, totals, List.of(product, shipping));

        // Then
        Assertions.assertThat(posted.orderId()).isEqualTo(ORDER_ID);
        Assertions.assertThat(posted.sourceShipmentId()).isEqualTo(SHIPMENT_ID);
        Assertions.assertThat(posted.lines().getFirst().cost().costVersionId()).isEqualTo(COST_ID);
        Assertions.assertThat(posted.lines().getFirst().cost().costVersion()).isEqualTo(7);
        Assertions.assertThat(posted.costAmount()).isEqualTo(600);
        Assertions.assertThat(posted.earnedPoints()).isEqualTo(9);
        Assertions.assertThat(posted.postingTime().businessDate()).isEqualTo(LocalDate.of(2026, 12, 30));
        Assertions.assertThat(posted.amounts().chargeAmount()).isEqualTo(1300);
    }

    @Test
    @DisplayName("返品赤伝を分離し再販不可損失のみ別計上、元伝票・元原価を変更しない")
    void postsPartialReturns() {
        // Given
        SaleDocument original = twoUnits();
        SaleLine source = original.lines().getFirst();
        ReturnLine first = ReturnLine.reverse(id(10), source, 1, 1,
                new LedgerAmounts(1100, 1, 999, 100, 1099), 1, 2);
        ReturnLine second = ReturnLine.reverse(id(11), source, 1, 0,
                new LedgerAmounts(1100, 0, 1000, 100, 1100), 0, 1);

        // When
        ReturnDocument postedFirst = postReturn(original, id(20), first, List.of());
        ReturnDocument postedSecond = postReturn(original, id(21), second, List.of(postedFirst));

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
        SaleDocument original = twoUnits();
        SaleLine source = original.lines().getFirst();
        ReturnLine first = ReturnLine.reverse(id(10), source, 1, 1,
                new LedgerAmounts(1100, 1, 999, 100, 1099), 1, 2);
        ReturnDocument posted = postReturn(original, id(20), first, List.of());
        ReturnLine overRefund = ReturnLine.reverse(id(11), source, 1, 0,
                new LedgerAmounts(1101, 0, 1001, 100, 1101), 0, 1);
        ReturnLine underRefund = ReturnLine.reverse(id(12), source, 1, 0,
                new LedgerAmounts(1099, 0, 999, 100, 1099), 0, 1);
        ReturnLine wrongPoints = ReturnLine.reverse(id(13), source, 1, 0,
                new LedgerAmounts(1100, 0, 1000, 100, 1100), 0, 2);
        ReturnLine second = ReturnLine.reverse(id(14), source, 1, 0,
                new LedgerAmounts(1100, 0, 1000, 100, 1100), 0, 1);
        ReturnDocument postedSecond = postReturn(original, id(21), second, List.of(posted));

        // When・Then
        Assertions.assertThatThrownBy(() -> postReturn(original, id(30), overRefund, List.of(posted)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> postReturn(original, id(31), underRefund, List.of(posted)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> postReturn(original, id(32), wrongPoints, List.of(posted)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> postReturn(original, id(20), first, List.of(posted)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> postReturn(original, id(33), second, List.of(posted, postedSecond)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("元受注明細・出荷ID・税率・原価版不一致の返品を拒否する")
    void rejectsUnmatchedOriginal() {
        // Given
        SaleDocument original = twoUnits();
        SaleLine source = original.lines().getFirst();
        LedgerAmounts refund = new LedgerAmounts(1100, 1, 999, 100, 1099);
        ReturnLine first = ReturnLine.reverse(id(10), source, 1, 0, refund, 1, 2);
        ReturnLine wrongCost = new ReturnLine(id(11), source.id(), source.sourceLineId(), SaleLineType.PRODUCT,
                -1, 0, refund.reverse(), -500, 1, 2, 1000, 500);
        ReturnLine wrongRate = new ReturnLine(id(12), source.id(), source.sourceLineId(), SaleLineType.PRODUCT,
                -1, 0, refund.reverse(), -600, 1, 2, 800, 600);
        ReturnLine wrongSource = new ReturnLine(id(13), source.id(), id(99), SaleLineType.PRODUCT,
                -1, 0, refund.reverse(), -600, 1, 2, 1000, 600);

        // When・Then
        Assertions.assertThatThrownBy(() -> postReturn(original, id(20), wrongCost, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> postReturn(original, id(21), wrongRate, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> postReturn(original, id(22), wrongSource, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> ReturnDocument.post(id(23), original.id(), ORDER_ID, id(99), id(24),
                id(25), RETURN_TIME, first.signedAmounts(), List.of(first), original, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("金額符号・関係・送料行の原価やポイント・文書合計の不一致を復元時に拒否する")
    void validatesAmountsAndLineTypes() {
        // Given
        LedgerAmounts amounts = new LedgerAmounts(100, 0, 90, 10, 100);
        SaleDocument original = twoUnits();

        // When・Then
        Assertions.assertThatThrownBy(() -> new LedgerAmounts(100, 101, 0, 0, -1))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new LedgerAmounts(100, 0, 90, 11, 100))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new SaleLine(id(1), PRODUCT_LINE_ID, SaleLineType.PRODUCT, PRODUCT, 1,
                amounts, 0, 0, 1000, null)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new SaleLine(id(1), SHIPPING_LINE_ID, SaleLineType.SHIPPING, null, 1,
                amounts, 0, 0, 1000, COST)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new SaleLine(id(1), SHIPPING_LINE_ID, SaleLineType.SHIPPING, null, 1,
                amounts, 0, 1, 1000, null)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new ReturnLine(id(10), id(1), SHIPPING_LINE_ID, SaleLineType.SHIPPING,
                1, 0, amounts.reverse(), 0, 0, 0, 1000, 0)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new ReturnLine(id(10), id(1), SHIPPING_LINE_ID, SaleLineType.SHIPPING,
                -1, 1, amounts.reverse(), 0, 0, 0, 1000, 0)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new SaleDocument(id(2), ORDER_ID, SHIPMENT_ID, SHIPMENT_EVENT_ID,
                SALE_TIME, amounts, original.lines())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("安全整数境界と原価乗算・伝票集計の範囲超過を拒否する")
    void validatesNumericBounds() {
        // Given
        LedgerAmounts maximum = new LedgerAmounts(SalesNumbers.MAX, 0, SalesNumbers.MAX, 0, SalesNumbers.MAX);
        CostSnapshot maximumCost = new CostSnapshot(COST_ID, 0, SalesNumbers.MAX);
        SaleLine first = new SaleLine(id(1), PRODUCT_LINE_ID, SaleLineType.PRODUCT, PRODUCT, 1,
                maximum, 0, 0, 0, maximumCost);
        SaleLine second = new SaleLine(id(2), SHIPPING_LINE_ID, SaleLineType.SHIPPING, null, 1,
                new LedgerAmounts(1, 0, 1, 0, 1), 0, 0, 0, null);

        // When・Then
        Assertions.assertThat(first.costAmount()).isEqualTo(SalesNumbers.MAX);
        Assertions.assertThat(maximum.reverse().grossAmount()).isEqualTo(-SalesNumbers.MAX);
        Assertions.assertThatThrownBy(() -> maximumCost.costFor(2)).isInstanceOf(ArithmeticException.class);
        Assertions.assertThatThrownBy(() -> maximumCost.costFor(SalesNumbers.MAX)).isInstanceOf(ArithmeticException.class);
        Assertions.assertThatThrownBy(() -> new LedgerAmounts(SalesNumbers.MAX + 1, 0, SalesNumbers.MAX + 1, 0,
                SalesNumbers.MAX + 1)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new SaleDocument(id(3), ORDER_ID, SHIPMENT_ID, SHIPMENT_EVENT_ID,
                SALE_TIME, maximum, List.of(first, second))).isInstanceOf(ArithmeticException.class);
    }

    @Test
    @DisplayName("JST業務日と処理時刻、IDの新規採番と復元、冪等キーの完全一致を守る")
    void preservesIdentityAndPostingTime() {
        // Given
        Instant atMidnight = Instant.parse("2026-12-30T15:00:00Z");
        SaleDocument original = twoUnits();
        UUID oldId = UUID.fromString("11111111-1111-4111-8111-111111111111");
        String key = " e\u0301 ";

        // When・Then
        Assertions.assertThat(PostingTime.recorded(atMidnight, POSTED).businessDate()).isEqualTo(LocalDate.of(2026, 12, 31));
        Assertions.assertThatThrownBy(() -> new PostingTime(LocalDate.of(2026, 12, 30), atMidnight, POSTED))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> PostingTime.recorded(POSTED, atMidnight))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(new SaleDocument(oldId, ORDER_ID, SHIPMENT_ID, SHIPMENT_EVENT_ID, SALE_TIME,
                original.amounts(), original.lines()).id()).isEqualTo(oldId);
        Assertions.assertThatThrownBy(() -> SaleDocument.post(oldId, ORDER_ID, SHIPMENT_ID, SHIPMENT_EVENT_ID,
                SALE_TIME, original.amounts(), original.lines())).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(new BusinessKey(key).value()).isEqualTo(key);
        Assertions.assertThat(new BusinessKey(key)).isNotEqualTo(new BusinessKey(" é "));
        Assertions.assertThat(new BusinessKey(key).toString()).doesNotContain(key);
        Assertions.assertThat(COST.toString()).doesNotContain("600");
    }

    @Test
    @DisplayName("名称と不透明キーはUnicodeコードポイント長を保持し不正Unicodeを拒否する")
    void validatesUnicodeAndImmutableLines() {
        // Given
        String supplementary = "🛍".repeat(200);
        SaleDocument original = twoUnits();
        List<SaleLine> lines = new ArrayList<>(original.lines());

        // When・Then
        Assertions.assertThat(new ProductSnapshot(SKU_ID, CATEGORY_ID, supplementary, "分類").skuName()).isEqualTo(supplementary);
        Assertions.assertThat(new BusinessKey(supplementary).value()).isEqualTo(supplementary);
        Assertions.assertThatThrownBy(() -> new BusinessKey(supplementary + "a")).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new ProductSnapshot(SKU_ID, CATEGORY_ID, "\uD800", "分類"))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new BusinessKey("\0")).isInstanceOf(ConstraintViolationException.class);
        SaleDocument restored = new SaleDocument(id(2), ORDER_ID, SHIPMENT_ID, SHIPMENT_EVENT_ID,
                SALE_TIME, original.amounts(), lines);
        lines.clear();
        Assertions.assertThat(restored.lines()).hasSize(1);
        Assertions.assertThatThrownBy(() -> restored.lines().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    private static SaleDocument twoUnits() {
        LedgerAmounts amounts = new LedgerAmounts(2200, 1, 1999, 200, 2199);
        SaleLine line = new SaleLine(id(1), PRODUCT_LINE_ID, SaleLineType.PRODUCT, PRODUCT, 2, amounts, 1, 3, 1000, COST);
        return SaleDocument.post(id(2), ORDER_ID, SHIPMENT_ID, SHIPMENT_EVENT_ID, SALE_TIME, amounts, List.of(line));
    }

    private static ReturnDocument postReturn(SaleDocument original, UUID id, ReturnLine line,
            List<ReturnDocument> previous) {
        UUID externalReturnId = new UUID(id.getMostSignificantBits(), id.getLeastSignificantBits() + 100);
        UUID eventId = new UUID(id.getMostSignificantBits(), id.getLeastSignificantBits() + 200);
        return ReturnDocument.post(id, original.id(), original.orderId(), original.sourceShipmentId(),
                externalReturnId, eventId, RETURN_TIME, line.signedAmounts(), List.of(line), original, previous);
    }

    private static UUID id(int number) {
        return new UUID(0x018f000000007000L, 0x8000000000000000L + number);
    }
}
