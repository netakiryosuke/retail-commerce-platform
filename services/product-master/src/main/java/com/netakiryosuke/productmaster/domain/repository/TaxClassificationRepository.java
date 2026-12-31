package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.TaxClassification;
import java.util.Optional;
import java.util.UUID;

public interface TaxClassificationRepository {
    Optional<TaxClassification> findById(UUID taxClassificationId);

    Optional<TaxClassification> findByIdForUpdate(UUID taxClassificationId);

    // 新規版0はINSERTのみ、版1以上は直前版に対する楽観UPDATEのみ。
    TaxClassification save(TaxClassification taxClassification);
}
