package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.TaxClassification;
import com.netakiryosuke.productmaster.domain.repository.TaxClassificationRepository;
import com.netakiryosuke.productmaster.domain.repository.ProductRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.time.Clock;
import java.util.UUID;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

// 未配線候補。公開時のMethod Security・冪等性・監査は別の必須作業。
class TaxApplicationService {
    private final TaxClassificationRepository taxClassificationRepository;
    private final ProductRepository productRepository;
    private final Clock clock;

    TaxApplicationService(TaxClassificationRepository taxClassificationRepository,
            ProductRepository productRepository, Clock clock) {
        this.taxClassificationRepository = taxClassificationRepository;
        this.productRepository = productRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public TaxClassification lookupClassification(UUID taxClassificationId) {
        return taxClassificationRepository.findById(taxClassificationId)
                .orElseThrow(() -> new IllegalArgumentException("Master not found"));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TaxClassification registerClassification(TaxClassification taxClassification) {
        if (taxClassification.id().version() != 7 || taxClassification.id().variant() != 2
                || taxClassification.status() != MasterStatus.ACTIVE || taxClassification.version() != 0) {
            throw new IllegalArgumentException("Initial master identity or state is invalid");
        }
        TaxClassification registered = new TaxClassification(taxClassification.id(), taxClassification.code(), taxClassification.name(),
                MasterStatus.ACTIVE, 0, clock.instant());
        taxClassificationRepository.insert(registered);
        return registered;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TaxClassification updateClassification(TaxClassification taxClassification, long expectedVersion) {
        TaxClassification current = lockMaster(taxClassification.id());
        requireVersion(current.version(), expectedVersion);
        if (!current.code().equals(taxClassification.code())) {
            throw new IllegalArgumentException("Master code cannot change");
        }
        TaxClassification updated = current.update(taxClassification.name(), clock.instant());
        taxClassificationRepository.update(updated, current.version());
        return updated;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void retireClassification(UUID taxClassificationId, long expectedVersion) {
        TaxClassification current = lockMaster(taxClassificationId);
        requireVersion(current.version(), expectedVersion);
        if (current.status() == MasterStatus.RETIRED) {
            return;
        }
        if (productRepository.hasActiveSkuForTaxClassification(taxClassificationId)) {
            throw new IllegalStateException("Master has active references");
        }
        taxClassificationRepository.update(current.retire(clock.instant()), current.version());
    }

    private TaxClassification lockMaster(UUID taxClassificationId) {
        return taxClassificationRepository.findByIdForUpdate(taxClassificationId)
                .orElseThrow(() -> new IllegalArgumentException("Master not found"));
    }

    private static void requireVersion(long actualVersion, long expectedVersion) {
        if (actualVersion != expectedVersion) {
            throw new IllegalStateException("Master version conflict");
        }
    }
}
