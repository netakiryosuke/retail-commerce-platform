package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import java.util.Optional;
import java.util.UUID;
import java.util.List;

public interface ProductCategoryRepository {
    Optional<ProductCategory> findById(UUID productCategoryId);

    Optional<ProductCategory> findByIdForUpdate(UUID productCategoryId);

    // 階層変更・廃止はREAD COMMITTEDの同一TXで、最初の階層読み取りより前に直列化する。
    List<ProductCategory> findAllForHierarchyUpdate();

    void insert(ProductCategory productCategory);

    void update(ProductCategory productCategory, long expectedVersion);
}
