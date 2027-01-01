package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.Brand;
import com.netakiryosuke.productmaster.domain.repository.BrandRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class BrandApplicationService {
    private final BrandRepository brandRepository;

    BrandApplicationService(BrandRepository brandRepository) {
        this.brandRepository = brandRepository;
    }

    @Transactional(readOnly = true)
    public Brand lookup(UUID brandId) {
        return brandRepository.findById(brandId)
                .orElseThrow(ProductResourceNotFoundException::new);
    }
}
