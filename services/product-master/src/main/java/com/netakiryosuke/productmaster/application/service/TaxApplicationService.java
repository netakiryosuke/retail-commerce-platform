package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.TaxClassification;
import com.netakiryosuke.productmaster.domain.repository.TaxClassificationRepository;
import com.netakiryosuke.productmaster.domain.entity.TaxRate;
import com.netakiryosuke.productmaster.domain.repository.TaxRateRepository;
import com.netakiryosuke.productmaster.domain.valueobject.SalesForm;
import java.time.LocalDate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TaxApplicationService {
    private final TaxClassificationRepository taxClassificationRepository;

    private final TaxRateRepository taxRateRepository;

    public TaxApplicationService(TaxClassificationRepository taxClassificationRepository, TaxRateRepository taxRateRepository) {
        this.taxClassificationRepository = taxClassificationRepository;
        this.taxRateRepository = taxRateRepository;
    }

    @PreAuthorize("@staffProductMethodAuthorization.canReadTaxClassification()")
    @Transactional(readOnly = true)
    public TaxClassification lookupClassification(UUID taxClassificationId) {
        return taxClassificationRepository.findById(taxClassificationId)
                .orElseThrow(ProductResourceNotFoundException::new);
    }

    @PreAuthorize("@staffProductMethodAuthorization.canReadTaxRate()")
    @Transactional(readOnly = true)
    public Page<TaxRate> searchRates(UUID taxClassificationId, SalesForm salesForm, LocalDate effectiveOn,
            Pageable pageable) {
        if (pageable == null || pageable.isUnpaged() || pageable.getPageSize() > 100) {
            throw new IllegalArgumentException("Invalid search page");
        }
        return taxRateRepository.findByTaxClassificationIdAndSalesFormAndEffectiveOn(
                taxClassificationId, salesForm, effectiveOn, pageable);
    }

    @PreAuthorize("@staffProductMethodAuthorization.canReadTaxRate()")
    @Transactional(readOnly = true)
    public TaxRate lookupRate(UUID taxRateId) {
        return taxRateRepository.findById(taxRateId).orElseThrow(ProductResourceNotFoundException::new);
    }

    @PreAuthorize("@staffProductMethodAuthorization.canReadTaxClassification()")
    @Transactional(readOnly = true)
    public Page<TaxClassification> searchClassifications(String taxClassificationCode, MasterStatus status,
            Pageable pageable) {
        return taxClassificationRepository.findByCodeAndStatus(taxClassificationCode, status, pageable);
    }
}
