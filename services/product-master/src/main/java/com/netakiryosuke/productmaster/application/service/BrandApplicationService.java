package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.Brand;
import com.netakiryosuke.productmaster.domain.repository.BrandRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BrandApplicationService {
    private final BrandRepository brandRepository;

    public BrandApplicationService(BrandRepository brandRepository) {
        this.brandRepository = brandRepository;
    }

    @PreAuthorize("@staffProductMethodAuthorization.canReadBrand()")
    @Transactional(readOnly = true)
    public Page<Brand> search(String brandCode, String brandName, MasterStatus status, Pageable pageable) {
        return brandRepository.findByCodeAndNameContainingAndStatus(brandCode, brandName, status, pageable);
    }

    @PreAuthorize("@staffProductMethodAuthorization.canReadBrand()")
    @Transactional(readOnly = true)
    public Brand lookup(UUID brandId) {
        return brandRepository.findById(brandId)
                .orElseThrow(ProductResourceNotFoundException::new);
    }
}
