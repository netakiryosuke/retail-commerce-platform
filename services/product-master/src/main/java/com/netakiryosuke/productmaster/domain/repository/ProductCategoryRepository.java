package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import java.util.Optional;
import java.util.UUID;
import java.util.List;

public interface ProductCategoryRepository {
    Optional<ProductCategory> findById(UUID productCategoryId);

    Optional<ProductCategory> findByIdForUpdate(UUID productCategoryId);

    // 階層変更・廃止はREAD COMMITTEDの同一TXで、最初の階層読み取りより前に直列化する。
    List<ProductCategory> findAllByOrderByIdAscForUpdate();

    // 新規版0はINSERTのみ、版1以上は直前版に対する楽観UPDATEのみ。
    ProductCategory save(ProductCategory productCategory);
}
