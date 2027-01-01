package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import com.netakiryosuke.productmaster.domain.repository.ProductCategoryRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ProductCategoryApplicationService {
    private final ProductCategoryRepository productCategoryRepository;

    ProductCategoryApplicationService(ProductCategoryRepository productCategoryRepository) {
        this.productCategoryRepository = productCategoryRepository;
    }

    @Transactional(readOnly = true)
    public ProductCategory lookup(UUID categoryId) {
        return productCategoryRepository.findById(categoryId)
                .orElseThrow(ProductResourceNotFoundException::new);
    }
}
