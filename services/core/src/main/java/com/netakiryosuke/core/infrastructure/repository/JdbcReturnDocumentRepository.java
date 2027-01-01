package com.netakiryosuke.core.infrastructure.repository;

import com.netakiryosuke.core.domain.entity.ReturnDocument;
import com.netakiryosuke.core.domain.entity.ReturnLine;
import com.netakiryosuke.core.domain.repository.ReturnDocumentRepository;
import com.netakiryosuke.core.domain.shared.SalesIdentifier;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.PostingTime;
import com.netakiryosuke.core.infrastructure.dao.ReturnDocumentDao;
import com.netakiryosuke.core.infrastructure.dto.ReturnDocumentRow;
import com.netakiryosuke.core.infrastructure.dto.ReturnLineRow;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcReturnDocumentRepository implements ReturnDocumentRepository {
    private final ReturnDocumentDao returnDocumentDao;

    public JdbcReturnDocumentRepository(ReturnDocumentDao returnDocumentDao) {
        this.returnDocumentDao = returnDocumentDao;
    }

    @Override
    public Optional<ReturnDocument> findById(UUID id) {
        return returnDocumentDao.selectById(id).map(this::toDomain);
    }

    @Override
    public Optional<ReturnDocument> findByOrderIdAndSourceReturnId(UUID orderId, UUID sourceReturnId) {
        return returnDocumentDao.selectIdByOrderIdAndSourceReturnId(orderId, sourceReturnId)
                .flatMap(this::findById);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<ReturnDocument> findBySaleDocumentIdForUpdate(UUID saleDocumentId) {
        returnDocumentDao.lockOriginalSaleLines(saleDocumentId);
        return returnDocumentDao.selectBySaleDocumentId(saleDocumentId).stream().map(this::toDomain).toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ReturnDocument save(ReturnDocument document) {
        SalesIdentifier.requireNewId(document.id());
        document.lines().forEach(line -> SalesIdentifier.requireNewId(line.id()));
        returnDocumentDao.lockOriginalSaleLines(document.saleDocumentId());
        returnDocumentDao.insertDocument(document);
        for (ReturnLine line : document.lines()) {
            returnDocumentDao.insertLine(document.id(), line);
        }
        return findById(document.id()).orElseThrow();
    }

    private ReturnDocument toDomain(ReturnDocumentRow row) {
        return new ReturnDocument(
                row.id(),
                row.saleDocumentId(),
                row.orderId(),
                row.originalShipmentId(),
                row.sourceReturnId(),
                row.eventId(),
                new PostingTime(row.businessDate(), row.occurredAt().toInstant(), row.postedAt().toInstant()),
                new LedgerAmounts(row.grossAmount(), row.discountAmount(), row.netAmount(), row.taxAmount(), row.cardAmount()),
                row.lines().stream().map(ReturnLineRow::toDomain).toList());
    }
}
