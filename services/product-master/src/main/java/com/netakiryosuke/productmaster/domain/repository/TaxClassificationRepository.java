package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.TaxClassification;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import java.util.Optional;
import java.util.UUID;

public interface TaxClassificationRepository {
    Page<TaxClassification> findByCodeAndStatus(String taxClassificationCode, MasterStatus status, Pageable pageable);

    Optional<TaxClassification> findById(UUID taxClassificationId);

    Optional<TaxClassification> findByCode(String code);

    Optional<TaxClassification> findByIdForUpdate(UUID taxClassificationId);

    TaxClassification save(TaxClassification taxClassification);
}
