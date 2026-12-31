package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.Brand;
import com.netakiryosuke.productmaster.domain.repository.BrandRepository;
import com.netakiryosuke.productmaster.domain.repository.ProductRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.time.Clock;
import java.util.UUID;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

// 未配線候補。公開時のMethod Security・冪等性・監査は別の必須作業。
class BrandApplicationService {
    private final BrandRepository brandRepository;
    private final ProductRepository productRepository;
    private final Clock clock;

    BrandApplicationService(BrandRepository brandRepository,
            ProductRepository productRepository, Clock clock) {
        this.brandRepository = brandRepository;
        this.productRepository = productRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Brand lookup(UUID brandId) {
        return brandRepository.findById(brandId)
                .orElseThrow(() -> new IllegalArgumentException("Master not found"));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Brand register(Brand brand) {
        if (brand.id().version() != 7 || brand.id().variant() != 2
                || brand.status() != MasterStatus.ACTIVE || brand.version() != 0) {
            throw new IllegalArgumentException("Initial master identity or state is invalid");
        }
        Brand registered = new Brand(brand.id(), brand.code(), brand.name(),
                MasterStatus.ACTIVE, 0, clock.instant());
        brandRepository.insert(registered);
        return registered;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Brand update(Brand brand, long expectedVersion) {
        Brand current = lockMaster(brand.id());
        requireVersion(current.version(), expectedVersion);
        if (!current.code().equals(brand.code())) {
            throw new IllegalArgumentException("Master code cannot change");
        }
        Brand updated = current.update(brand.name(), clock.instant());
        brandRepository.update(updated, current.version());
        return updated;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void retire(UUID brandId, long expectedVersion) {
        Brand current = lockMaster(brandId);
        requireVersion(current.version(), expectedVersion);
        if (current.status() == MasterStatus.RETIRED) {
            return;
        }
        if (productRepository.hasActiveProductForBrand(brandId)) {
            throw new IllegalStateException("Master has active references");
        }
        brandRepository.update(current.retire(clock.instant()), current.version());
    }

    private Brand lockMaster(UUID brandId) {
        return brandRepository.findByIdForUpdate(brandId)
                .orElseThrow(() -> new IllegalArgumentException("Master not found"));
    }

    private static void requireVersion(long actualVersion, long expectedVersion) {
        if (actualVersion != expectedVersion) {
            throw new IllegalStateException("Master version conflict");
        }
    }
}
