package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.Brand;
import java.util.Optional;
import java.util.UUID;

public interface BrandRepository {
    Optional<Brand> findById(UUID brandId);

    Optional<Brand> findByIdForUpdate(UUID brandId);

    void insert(Brand brand);

    void update(Brand brand, long expectedVersion);
}
