package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.Product;
import com.netakiryosuke.productmaster.domain.entity.Sku;
import com.netakiryosuke.productmaster.domain.repository.ProductRepository;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductApplicationService {
    private final ProductRepository productRepository;

    public ProductApplicationService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    @PreAuthorize("@staffProductMethodAuthorization.canReadProduct()")
    @Transactional(readOnly = true)
    public Product lookup(UUID productId) {
        return loadProduct(productId);
    }

    @PreAuthorize("@staffProductMethodAuthorization.canReadProduct()")
    @Transactional(readOnly = true)
    public Sku lookupSku(UUID productId, UUID skuId) {
        Product product = loadProduct(productId);
        try {
            return product.lookupSku(skuId);
        } catch (IllegalArgumentException exception) {
            throw new ProductResourceNotFoundException(exception);
        }
    }

    private Product loadProduct(UUID productId) {
        return productRepository.findById(productId)
                .orElseThrow(ProductResourceNotFoundException::new);
    }
}
