package com.netakiryosuke.core.support;

import com.netakiryosuke.core.domain.entity.SaleDocument;
import com.netakiryosuke.core.domain.entity.SaleLine;
import com.netakiryosuke.core.domain.valueobject.CostSnapshot;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.PostingTime;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import com.netakiryosuke.core.infrastructure.dao.SaleDocumentDao.SaleDocumentRow;
import com.netakiryosuke.core.infrastructure.dao.SaleDocumentDao.SaleLineRow;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

public final class SaleDocumentTestData {
    private SaleDocumentTestData() {}

    public static SaleDocument document(Instant occurredAt) {
        LedgerAmounts amounts = new LedgerAmounts(2200, 1, 1999, 200, 2199);
        SaleLine line = new SaleLine(id(), UUID.randomUUID(), SaleLineType.PRODUCT,
                new ProductSnapshot(UUID.randomUUID(), UUID.randomUUID(), "試験商品", "分類"), 2,
                amounts, 1, 3, 1000, new CostSnapshot(UUID.randomUUID(), 7, 600));
        return SaleDocument.post(id(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                PostingTime.recorded(occurredAt, occurredAt), amounts, List.of(line));
    }

    public static SaleDocumentRow row(SaleDocument document) {
        return new SaleDocumentRow(document.id(), document.orderId(), document.sourceShipmentId(), document.eventId(),
                document.postingTime().businessDate(), document.postingTime().occurredAt().atOffset(ZoneOffset.UTC),
                document.postingTime().postedAt().atOffset(ZoneOffset.UTC), document.amounts().grossAmount(),
                document.amounts().discountAmount(), document.amounts().netAmount(), document.amounts().taxAmount(),
                document.amounts().chargeAmount(), document.lines().stream().map(line -> {
                    ProductSnapshot product = line.product();
                    CostSnapshot cost = line.cost();
                    return new SaleLineRow(line.id(), line.sourceLineId(), line.lineType().name(),
                            product == null ? null : product.skuId(), product == null ? null : product.commonCategoryId(),
                            product == null ? null : product.categoryName(), product == null ? null : product.skuName(),
                            line.quantity(), line.amounts().grossAmount(), line.amounts().discountAmount(),
                            line.amounts().netAmount(), line.amounts().taxAmount(), line.amounts().chargeAmount(),
                            line.usedPoints(), line.earnedPoints(), line.taxRateBasisPoints(),
                            cost == null ? 0 : cost.unitCost(), cost == null ? null : cost.costVersionId(),
                            cost == null ? null : cost.costVersion());
                }).toList());
    }

    private static UUID id() {
        return new UUID(0x0195f8ab12347000L, UUID.randomUUID().getLeastSignificantBits());
    }
}
