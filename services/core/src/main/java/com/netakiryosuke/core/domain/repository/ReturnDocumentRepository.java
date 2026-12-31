package com.netakiryosuke.core.domain.repository;

import com.netakiryosuke.core.domain.entity.ReturnDocument;
import java.util.Optional;
import java.util.UUID;

public interface ReturnDocumentRepository {
    Optional<ReturnDocument> findById(UUID id);
    ReturnDocument save(ReturnDocument document);
}
