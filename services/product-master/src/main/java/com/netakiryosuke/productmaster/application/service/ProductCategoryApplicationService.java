package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import com.netakiryosuke.productmaster.domain.repository.ProductCategoryRepository;
import com.netakiryosuke.productmaster.domain.repository.ProductRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.time.Clock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

// 未配線候補。公開時のMethod Security・冪等性・監査は別の必須作業。
class ProductCategoryApplicationService {
    private final ProductCategoryRepository productCategoryRepository;
    private final ProductRepository productRepository;
    private final Clock clock;

    ProductCategoryApplicationService(ProductCategoryRepository productCategoryRepository,
            ProductRepository productRepository, Clock clock) {
        this.productCategoryRepository = productCategoryRepository;
        this.productRepository = productRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public ProductCategory lookup(UUID productCategoryId) {
        return productCategoryRepository.findById(productCategoryId)
                .orElseThrow(() -> new IllegalArgumentException("Category not found"));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ProductCategory register(ProductCategory productCategory) {
        if (productCategory.id().version() != 7 || productCategory.id().variant() != 2
                || productCategory.status() != MasterStatus.ACTIVE || productCategory.version() != 0) {
            throw new IllegalArgumentException("Initial category identity or state is invalid");
        }
        List<ProductCategory> hierarchy = productCategoryRepository.findAllForHierarchyUpdate();
        validateParent(productCategory.id(), productCategory.parentId(), hierarchy);
        ProductCategory registered = new ProductCategory(productCategory.id(), productCategory.code(),
                productCategory.name(), productCategory.parentId(), MasterStatus.ACTIVE, 0, clock.instant());
        productCategoryRepository.insert(registered);
        return registered;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ProductCategory update(ProductCategory productCategory, long expectedVersion) {
        List<ProductCategory> hierarchy = productCategoryRepository.findAllForHierarchyUpdate();
        ProductCategory current = lockCategory(productCategory.id());
        requireVersion(current.version(), expectedVersion);
        if (!current.code().equals(productCategory.code())) {
            throw new IllegalArgumentException("Category code cannot change");
        }
        validateParent(current.id(), productCategory.parentId(), hierarchy);
        ProductCategory updated = current.update(productCategory.name(), productCategory.parentId(), clock.instant());
        productCategoryRepository.update(updated, current.version());
        return updated;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void retire(UUID productCategoryId, long expectedVersion) {
        List<ProductCategory> hierarchy = productCategoryRepository.findAllForHierarchyUpdate();
        ProductCategory current = lockCategory(productCategoryId);
        requireVersion(current.version(), expectedVersion);
        if (current.status() == MasterStatus.RETIRED) {
            return;
        }
        boolean activeChildExists = hierarchy.stream().anyMatch(category ->
                productCategoryId.equals(category.parentId()) && category.status() == MasterStatus.ACTIVE);
        if (activeChildExists || productRepository.hasActiveProductForCategory(productCategoryId)) {
            throw new IllegalStateException("Category has active references");
        }
        productCategoryRepository.update(current.retire(clock.instant()), current.version());
    }

    private ProductCategory lockCategory(UUID productCategoryId) {
        return productCategoryRepository.findByIdForUpdate(productCategoryId)
                .orElseThrow(() -> new IllegalArgumentException("Category not found"));
    }

    private static void validateParent(UUID categoryId, UUID parentId, List<ProductCategory> hierarchy) {
        Map<UUID, ProductCategory> categoryById = new HashMap<>();
        for (ProductCategory category : hierarchy) {
            categoryById.put(category.id(), category);
        }
        Set<UUID> visitedCategoryIds = new HashSet<>();
        visitedCategoryIds.add(categoryId);
        UUID nextParentId = parentId;
        while (nextParentId != null) {
            if (!visitedCategoryIds.add(nextParentId)) {
                throw new IllegalStateException("Category hierarchy has a cycle");
            }
            ProductCategory parent = categoryById.get(nextParentId);
            if (parent == null || parent.status() != MasterStatus.ACTIVE) {
                throw new IllegalStateException("Parent category is not active");
            }
            nextParentId = parent.parentId();
        }
    }

    private static void requireVersion(long actualVersion, long expectedVersion) {
        if (actualVersion != expectedVersion) {
            throw new IllegalStateException("Category version conflict");
        }
    }
}
