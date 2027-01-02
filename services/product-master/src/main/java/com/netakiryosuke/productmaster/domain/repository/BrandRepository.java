package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.Brand;
import java.util.Optional;
import java.util.UUID;

public interface BrandRepository {
    Optional<Brand> findById(UUID brandId);

    Optional<Brand> findByCode(String code);

    Optional<Brand> findByIdForUpdate(UUID brandId);

    Brand save(Brand brand);
}
