package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.Brand;
import java.util.Optional;
import java.util.UUID;

public interface BrandRepository {
    Optional<Brand> findById(UUID brandId);

    Optional<Brand> findByIdForUpdate(UUID brandId);

    // 新規版0はINSERTのみ、版1以上は直前版に対する楽観UPDATEのみ。
    Brand save(Brand brand);
}
