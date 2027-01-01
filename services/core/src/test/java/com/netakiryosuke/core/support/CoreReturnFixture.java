package com.netakiryosuke.core.support;

import com.netakiryosuke.core.domain.entity.ReturnDocument;
import com.netakiryosuke.core.domain.entity.ReturnLine;
import com.netakiryosuke.core.domain.entity.SaleDocument;
import com.netakiryosuke.core.domain.entity.SaleLine;
import com.netakiryosuke.core.domain.valueobject.CostSnapshot;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.PostingTime;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import com.netakiryosuke.core.infrastructure.dto.ReturnDocumentRow;
import com.netakiryosuke.core.infrastructure.dto.ReturnLineRow;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

public final class CoreReturnFixture {
    public static final Instant NOW = Instant.parse("2027-01-01T00:00:00.123456Z");

    private CoreReturnFixture() {
    }

    public static SaleDocument sale() {
        LedgerAmounts amounts = new LedgerAmounts(2200, 1, 1999, 200, 2199);
        SaleLine line = new SaleLine(id(), UUID.randomUUID(), SaleLineType.PRODUCT,
                new ProductSnapshot(UUID.randomUUID(), UUID.randomUUID(), "試験商品", "分類"), 2,
                amounts, 1, 3, 1000, new CostSnapshot(UUID.randomUUID(), 7, 600));
        return SaleDocument.post(id(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                PostingTime.recorded(NOW, NOW), amounts, List.of(line));
    }

    public static ReturnDocument first(SaleDocument sale) {
        LedgerAmounts refunded = new LedgerAmounts(1100, 1, 999, 100, 1099);
        ReturnLine line = ReturnLine.reverse(id(), sale.lines().getFirst(), 1, 0, refunded, 1, 2);
        return ReturnDocument.post(id(), sale.id(), sale.orderId(), sale.sourceShipmentId(), UUID.randomUUID(),
                UUID.randomUUID(), PostingTime.recorded(NOW.plusSeconds(1), NOW.plusSeconds(2)),
                line.signedAmounts(), List.of(line), sale, List.of());
    }

    public static ReturnDocument second(SaleDocument sale, ReturnDocument first) {
        LedgerAmounts refunded = new LedgerAmounts(1100, 0, 1000, 100, 1100);
        ReturnLine line = ReturnLine.reverse(id(), sale.lines().getFirst(), 1, 1, refunded, 0, 1);
        return ReturnDocument.post(id(), sale.id(), sale.orderId(), sale.sourceShipmentId(), UUID.randomUUID(),
                UUID.randomUUID(), PostingTime.recorded(NOW.plusSeconds(3), NOW.plusSeconds(4)),
                line.signedAmounts(), List.of(line), sale, List.of(first));
    }

    public static ReturnDocumentRow row(ReturnDocument document) {
        LedgerAmounts amounts = document.signedAmounts();
        return new ReturnDocumentRow(document.id(), document.saleDocumentId(), document.orderId(),
                document.originalShipmentId(), document.sourceReturnId(), document.eventId(),
                document.postingTime().businessDate(), document.postingTime().occurredAt().atOffset(ZoneOffset.UTC),
                document.postingTime().postedAt().atOffset(ZoneOffset.UTC), amounts.grossAmount(),
                amounts.discountAmount(), amounts.netAmount(), amounts.taxAmount(), amounts.chargeAmount(),
                document.lines().stream().map(CoreReturnFixture::lineRow).toList());
    }

    private static ReturnLineRow lineRow(ReturnLine line) {
        LedgerAmounts amounts = line.signedAmounts();
        return new ReturnLineRow(line.id(), line.saleLineId(), line.originalLineId(), line.lineType().name(),
                line.signedQuantity(), line.resellableQuantity(), amounts.grossAmount(), amounts.discountAmount(),
                amounts.netAmount(), amounts.taxAmount(), amounts.chargeAmount(), line.signedCostAmount(),
                line.usedPointsReturned(), line.earnedPointsRevoked(), line.taxRateBasisPoints(), line.returnLoss());
    }

    public static UUID id() {
        return new UUID(0x0195f8ab12347000L, UUID.randomUUID().getLeastSignificantBits());
    }
}
