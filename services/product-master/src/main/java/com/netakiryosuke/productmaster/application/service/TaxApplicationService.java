package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.TaxClassification;
import com.netakiryosuke.productmaster.domain.repository.TaxClassificationRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class TaxApplicationService {
    private final TaxClassificationRepository taxClassificationRepository;

    TaxApplicationService(TaxClassificationRepository taxClassificationRepository) {
        this.taxClassificationRepository = taxClassificationRepository;
    }

    @Transactional(readOnly = true)
    public TaxClassification lookupClassification(UUID taxClassificationId) {
        return taxClassificationRepository.findById(taxClassificationId)
                .orElseThrow(ProductResourceNotFoundException::new);
    }
}
