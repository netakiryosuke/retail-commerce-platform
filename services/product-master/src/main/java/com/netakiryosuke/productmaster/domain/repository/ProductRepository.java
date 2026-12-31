package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.Product;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.util.Optional;
import java.util.UUID;

public interface ProductRepository {
    Optional<Product> findById(UUID productId);

    // 集約変更を行うApplicationServiceのトランザクション内で使用する。
    Optional<Product> findByIdForUpdate(UUID productId);

    boolean existsByBrandIdAndStatus(UUID brandId, MasterStatus status);

    boolean existsByCategoryIdAndStatus(UUID categoryId, MasterStatus status);

    boolean existsBySkusTaxClassificationIdAndSkusStatus(UUID taxClassificationId, MasterStatus status);

    // 新規版0はINSERTのみ、版1以上は直前版に対する楽観UPDATEのみ。
    // ApplicationServiceは参照先マスタをロックして有効状態を再確認し、商品変更と同一TXで保存する。
    Product save(Product product);
}
