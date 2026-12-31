package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import com.netakiryosuke.productmaster.domain.repository.ProductCategoryRepository;
import com.netakiryosuke.productmaster.domain.repository.ProductRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

class ProductCategoryApplicationServiceTest {
    private static final UUID ROOT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID CHILD_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private final ProductCategoryRepository categoryRepository = Mockito.mock(ProductCategoryRepository.class);
    private final ProductRepository productRepository = Mockito.mock(ProductRepository.class);
    private final ProductCategoryApplicationService service = new ProductCategoryApplicationService(
            categoryRepository, productRepository, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    @DisplayName("階層ロック後に間接的な親子循環を拒否する")
    void rejectsIndirectCategoryCycle() {
        ProductCategory root = category(ROOT_ID, null);
        ProductCategory child = category(CHILD_ID, ROOT_ID);
        Mockito.when(categoryRepository.findAllForHierarchyUpdate()).thenReturn(List.of(root, child));
        Mockito.when(categoryRepository.findByIdForUpdate(ROOT_ID)).thenReturn(Optional.of(root));

        Assertions.assertThatThrownBy(() -> service.update(category(ROOT_ID, CHILD_ID), 0))
                .isInstanceOf(IllegalStateException.class);
        InOrder order = Mockito.inOrder(categoryRepository);
        order.verify(categoryRepository).findAllForHierarchyUpdate();
        order.verify(categoryRepository).findByIdForUpdate(ROOT_ID);
        Mockito.verify(categoryRepository, Mockito.never())
                .update(Mockito.any(ProductCategory.class), Mockito.anyLong());
    }

    @Test
    @DisplayName("分類廃止前に行をロックし、参照中の商品があれば拒否する")
    void rejectsRetirementWhileReferenced() {
        ProductCategory category = category(ROOT_ID, null);
        Mockito.when(categoryRepository.findAllForHierarchyUpdate()).thenReturn(List.of(category));
        Mockito.when(categoryRepository.findByIdForUpdate(ROOT_ID)).thenReturn(Optional.of(category));
        Mockito.when(productRepository.hasActiveProductForCategory(ROOT_ID)).thenReturn(true);

        Assertions.assertThatThrownBy(() -> service.retire(ROOT_ID, 0)).isInstanceOf(IllegalStateException.class);
        InOrder order = Mockito.inOrder(categoryRepository, productRepository);
        order.verify(categoryRepository).findAllForHierarchyUpdate();
        order.verify(categoryRepository).findByIdForUpdate(ROOT_ID);
        order.verify(productRepository).hasActiveProductForCategory(ROOT_ID);
        Mockito.verify(categoryRepository, Mockito.never())
                .update(Mockito.any(ProductCategory.class), Mockito.anyLong());
    }

    private static ProductCategory category(UUID categoryId, UUID parentId) {
        return new ProductCategory(categoryId, "C-" + categoryId, "分類", parentId, MasterStatus.ACTIVE, 0, NOW);
    }
}
