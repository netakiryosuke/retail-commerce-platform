package com.netakiryosuke.productmaster.domain.service;

import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public final class ProductCategoryDomainService {
    public void requireValidParent(ProductCategory candidate, List<ProductCategory> categories) {
        UUID parentId = candidate.parentId();
        if (parentId == null) {
            return;
        }
        Map<UUID, ProductCategory> categoriesById = new HashMap<>();
        for (ProductCategory category : categories) {
            if (categoriesById.putIfAbsent(category.id(), category) != null) {
                throw new IllegalStateException("Duplicate category in hierarchy");
            }
        }
        ProductCategory parent = categoriesById.get(parentId);
        if (parent == null || parent.status() != MasterStatus.ACTIVE) {
            throw new IllegalArgumentException("Parent category must exist and be active");
        }

        Set<UUID> visited = new HashSet<>();
        UUID ancestorId = parentId;
        while (ancestorId != null) {
            if (candidate.id().equals(ancestorId)) {
                throw new IllegalArgumentException("Category cannot be moved under its descendant");
            }
            ProductCategory ancestor = categoriesById.get(ancestorId);
            if (ancestor == null || !visited.add(ancestorId)) {
                throw new IllegalStateException("Inconsistent category hierarchy");
            }
            ancestorId = ancestor.parentId();
        }
    }
}
