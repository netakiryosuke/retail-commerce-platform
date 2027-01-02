package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import java.util.Optional;
import java.util.UUID;
import java.util.List;

public interface ProductCategoryRepository {
    Optional<ProductCategory> findById(UUID productCategoryId);

    Optional<ProductCategory> findByCode(String code);

    Optional<ProductCategory> findByIdForUpdate(UUID productCategoryId);

    List<ProductCategory> findAllByOrderByIdAscForUpdate();

    ProductCategory save(ProductCategory productCategory);
}
