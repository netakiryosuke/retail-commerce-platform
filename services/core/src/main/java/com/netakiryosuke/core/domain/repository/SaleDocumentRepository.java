package com.netakiryosuke.core.domain.repository;

import com.netakiryosuke.core.domain.entity.SaleDocument;
import java.util.Optional;
import java.util.UUID;

public interface SaleDocumentRepository {
    Optional<SaleDocument> findById(UUID id);
    SaleDocument save(SaleDocument document);
}
