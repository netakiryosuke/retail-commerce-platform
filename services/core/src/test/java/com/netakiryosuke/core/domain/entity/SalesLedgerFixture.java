package com.netakiryosuke.core.domain.entity;

import com.netakiryosuke.core.domain.valueobject.CostSnapshot;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.PostingTime;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

final class SalesLedgerFixture {
    private SalesLedgerFixture() {
    }

    static final UUID ORDER_ID = UUID.fromString("018f0000-0000-7000-8000-000000000001");
    static final UUID SHIPMENT_ID = UUID.fromString("018f0000-0000-7000-8000-000000000004");
    static final UUID SHIPMENT_EVENT_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    static final UUID PRODUCT_LINE_ID = UUID.fromString("018f0000-0000-7000-8000-000000000006");
    static final UUID SHIPPING_LINE_ID = UUID.fromString("018f0000-0000-7000-8000-000000000007");
    static final UUID SKU_ID = UUID.fromString("66666666-6666-4666-8666-666666666666");
    static final UUID CATEGORY_ID = UUID.fromString("77777777-7777-4777-8777-777777777777");
    static final UUID COST_ID = UUID.fromString("88888888-8888-4888-8888-888888888888");
    static final Instant OCCURRED = Instant.parse("2026-12-30T10:00:00Z");
    static final Instant POSTED = Instant.parse("2026-12-31T00:00:00Z");
    static final PostingTime SALE_TIME = PostingTime.recorded(OCCURRED, POSTED);
    static final PostingTime RETURN_TIME = PostingTime.recorded(POSTED.plusSeconds(60), POSTED.plusSeconds(120));
    static final ProductSnapshot PRODUCT = new ProductSnapshot(SKU_ID, CATEGORY_ID, "食品", "共通分類");
    static final CostSnapshot COST = new CostSnapshot(COST_ID, 7, 600);

    static SaleDocument twoUnits() {
        LedgerAmounts amounts = new LedgerAmounts(2200, 1, 1999, 200, 2199);
        SaleLine line = new SaleLine(id(1), PRODUCT_LINE_ID, SaleLineType.PRODUCT, PRODUCT, 2, amounts, 1, 3, 1000, COST);
        return SaleDocument.post(id(2), ORDER_ID, SHIPMENT_ID, SHIPMENT_EVENT_ID, SALE_TIME, amounts, List.of(line));
    }

    static UUID id(int number) {
        return new UUID(0x018f000000007000L, 0x8000000000000000L + number);
    }
}
