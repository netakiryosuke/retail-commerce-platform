package com.netakiryosuke.productmaster.domain.service;

import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProductCategoryDomainServiceTest {
    private final ProductCategoryDomainService service = new ProductCategoryDomainService();

    @Test
    @DisplayName("ルート登録・有効な親への追加・子分類のルート移動を許可する")
    void acceptsRootAndActiveParent() {
        // Given
        ProductCategory root = category(null);
        ProductCategory child = category(root.id());

        // When・Then
        Assertions.assertThatCode(() -> service.requireValidParent(root, List.of())).doesNotThrowAnyException();
        Assertions.assertThatCode(() -> service.requireValidParent(child, List.of(root))).doesNotThrowAnyException();
        Assertions.assertThatCode(() -> service.requireValidParent(
                child.update("移動", null, Instant.EPOCH), List.of(root, child))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("存在しない親と廃止済みの親を拒否する")
    void rejectsUnavailableParent() {
        // Given
        ProductCategory retired = category(null).retire(Instant.EPOCH);
        ProductCategory child = category(retired.id());

        // When・Then
        Assertions.assertThatThrownBy(() -> service.requireValidParent(child, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> service.requireValidParent(child, List.of(retired)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("孫分類への付け替えで生じる循環を一覧順に依存せず拒否する")
    void rejectsDescendantAsParent() {
        // Given
        ProductCategory root = category(null);
        ProductCategory child = category(root.id());
        ProductCategory grandchild = category(child.id());
        ProductCategory moved = root.update("移動", grandchild.id(), Instant.EPOCH);

        // When・Then
        Assertions.assertThatThrownBy(() -> service.requireValidParent(moved, List.of(grandchild, root, child)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("保存済み階層の循環・祖先欠落・ID重複を入力違反と区別する")
    void rejectsCorruptHierarchy() {
        // Given
        ProductCategory root = category(null);
        ProductCategory child = category(root.id());
        ProductCategory cyclic = root.update("循環", child.id(), Instant.EPOCH);
        ProductCategory candidate = category(child.id());

        // When・Then
        Assertions.assertThatThrownBy(() -> service.requireValidParent(candidate, List.of(child, cyclic)))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> service.requireValidParent(candidate, List.of(child)))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> service.requireValidParent(candidate, List.of(child, root, root)))
                .isInstanceOf(IllegalStateException.class);
    }

    private static ProductCategory category(UUID parentId) {
        UUID id = UUID.randomUUID();
        return new ProductCategory(id, id.toString(), "分類", parentId, MasterStatus.ACTIVE, 0, Instant.EPOCH);
    }
}
