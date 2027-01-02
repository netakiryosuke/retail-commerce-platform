package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import java.util.Optional;
import java.util.UUID;
import java.util.List;

public interface ProductCategoryRepository {
    Page<ProductCategory> findByCodeAndNameContainingAndParentIdAndStatus(String categoryCode, String categoryName, UUID parentCategoryId, MasterStatus status, Pageable pageable);

    Optional<ProductCategory> findById(UUID productCategoryId);

    Optional<ProductCategory> findByCode(String code);

    Optional<ProductCategory> findByIdForUpdate(UUID productCategoryId);

    List<ProductCategory> findAllByOrderByIdAscForUpdate();

    ProductCategory save(ProductCategory productCategory);
}
