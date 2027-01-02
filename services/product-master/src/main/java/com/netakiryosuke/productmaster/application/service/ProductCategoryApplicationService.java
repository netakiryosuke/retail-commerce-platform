package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import com.netakiryosuke.productmaster.domain.repository.ProductCategoryRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductCategoryApplicationService {
    private final ProductCategoryRepository productCategoryRepository;

    public ProductCategoryApplicationService(ProductCategoryRepository productCategoryRepository) {
        this.productCategoryRepository = productCategoryRepository;
    }

    @PreAuthorize("@staffProductMethodAuthorization.canReadCategory()")
    @Transactional(readOnly = true)
    public ProductCategory lookup(UUID categoryId) {
        return productCategoryRepository.findById(categoryId)
                .orElseThrow(ProductResourceNotFoundException::new);
    }

    @PreAuthorize("@staffProductMethodAuthorization.canReadCategory()")
    @Transactional(readOnly = true)
    public Page<ProductCategory> search(String categoryCode, String categoryName, UUID parentCategoryId,
            MasterStatus status, Pageable pageable) {
        return productCategoryRepository.findByCodeAndNameContainingAndParentIdAndStatus(
                categoryCode, categoryName, parentCategoryId, status, pageable);
    }
}
