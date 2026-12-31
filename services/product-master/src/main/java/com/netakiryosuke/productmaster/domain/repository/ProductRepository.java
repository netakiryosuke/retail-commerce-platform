package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.Product;
import java.util.Optional;
import java.util.UUID;

public interface ProductRepository {
    Optional<Product> findById(UUID productId);

    // 集約変更を行うApplicationServiceのトランザクション内で使用する。
    Optional<Product> findByIdForUpdate(UUID productId);

    boolean hasActiveProductForBrand(UUID brandId);

    boolean hasActiveProductForCategory(UUID categoryId);

    boolean hasActiveSkuForTaxClassification(UUID taxClassificationId);

    // ApplicationServiceは参照先マスタをロックして有効状態を再確認し、商品変更と同一TXで保存する。
    void insert(Product product);

    void update(Product product, long expectedVersion);
}
