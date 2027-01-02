package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.Brand;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface BrandRepository {
    Page<Brand> findByCodeAndNameContainingAndStatus(String brandCode, String brandName, MasterStatus status, Pageable pageable);

    Optional<Brand> findById(UUID brandId);

    Optional<Brand> findByCode(String code);

    Optional<Brand> findByIdForUpdate(UUID brandId);

    Brand save(Brand brand);
}
