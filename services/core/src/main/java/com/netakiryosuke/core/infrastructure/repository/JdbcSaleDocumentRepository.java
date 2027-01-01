package com.netakiryosuke.core.infrastructure.repository;

import com.netakiryosuke.core.domain.entity.SaleDocument;
import com.netakiryosuke.core.domain.entity.SaleLine;
import com.netakiryosuke.core.domain.repository.SaleDocumentRepository;
import com.netakiryosuke.core.domain.shared.SalesIdentifier;
import com.netakiryosuke.core.domain.valueobject.CostSnapshot;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.PostingTime;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import com.netakiryosuke.core.infrastructure.dao.SaleDocumentDao;
import com.netakiryosuke.core.infrastructure.dao.SaleDocumentDao.SaleLineRow;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcSaleDocumentRepository implements SaleDocumentRepository {
    private final SaleDocumentDao saleDocumentDao;

    public JdbcSaleDocumentRepository(SaleDocumentDao saleDocumentDao) {
        this.saleDocumentDao = saleDocumentDao;
    }

    @Override
    public Optional<SaleDocument> findById(UUID id) {
        return saleDocumentDao.selectById(id).map(row -> new SaleDocument(
                row.id(), row.orderId(), row.sourceShipmentId(), row.eventId(),
                new PostingTime(row.businessDate(), row.occurredAt().toInstant(), row.postedAt().toInstant()),
                new LedgerAmounts(row.grossAmount(), row.discountAmount(), row.netAmount(), row.taxAmount(), row.cardAmount()),
                row.lines().stream().map(JdbcSaleDocumentRepository::toSaleLine).toList()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public SaleDocument save(SaleDocument document) {
        SalesIdentifier.requireNewId(document.id());
        document.lines().forEach(line -> SalesIdentifier.requireNewId(line.id()));
        saleDocumentDao.insertDocument(document);
        for (SaleLine line : document.lines()) {
            saleDocumentDao.insertLine(document.id(), line);
        }
        return findById(document.id()).orElseThrow();
    }

    private static SaleLine toSaleLine(SaleLineRow row) {
        SaleLineType type = SaleLineType.valueOf(row.lineType());
        ProductSnapshot product = type == SaleLineType.PRODUCT
                ? new ProductSnapshot(row.skuId(), row.commonCategoryId(), row.skuName(), row.categoryName()) : null;
        CostSnapshot cost = type == SaleLineType.PRODUCT
                ? new CostSnapshot(row.costVersionId(), row.costVersion(), row.unitCost()) : null;
        LedgerAmounts amounts = new LedgerAmounts(row.grossAmount(), row.discountAmount(),
                row.netAmount(), row.taxAmount(), row.chargeAmount());
        return new SaleLine(row.id(), row.sourceLineId(), type, product, row.quantity(), amounts,
                row.usedPoints(), row.earnedPoints(), row.taxRateBasisPoints(), cost);
    }
}
