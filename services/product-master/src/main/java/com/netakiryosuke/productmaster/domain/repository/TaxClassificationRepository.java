package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.TaxClassification;
import java.util.Optional;
import java.util.UUID;

public interface TaxClassificationRepository {
    Optional<TaxClassification> findById(UUID taxClassificationId);

    Optional<TaxClassification> findByIdForUpdate(UUID taxClassificationId);

    void insert(TaxClassification taxClassification);

    void update(TaxClassification taxClassification, long expectedVersion);
}
