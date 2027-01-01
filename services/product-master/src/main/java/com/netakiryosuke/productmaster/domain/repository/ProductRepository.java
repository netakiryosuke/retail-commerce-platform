package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.Product;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.util.Optional;
import java.util.UUID;

public interface ProductRepository {
    Optional<Product> findById(UUID productId);

    Optional<Product> findByIdForUpdate(UUID productId);

    boolean existsByBrandIdAndStatus(UUID brandId, MasterStatus status);

    boolean existsByCategoryIdAndStatus(UUID categoryId, MasterStatus status);

    boolean existsBySkusTaxClassificationIdAndSkusStatus(UUID taxClassificationId, MasterStatus status);

    Product save(Product product);
}
