package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import com.netakiryosuke.productmaster.domain.repository.ProductCategoryRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mockito;
import org.springframework.dao.DataAccessResourceFailureException;

class ProductCategoryApplicationServiceTest {
    private final UUID categoryId = UUID.fromString("0195f8ab-1234-7000-8000-000000000001");
    private final ProductCategoryRepository productCategoryRepository = Mockito.mock(ProductCategoryRepository.class);
    private final ProductCategoryApplicationService service = new ProductCategoryApplicationService(productCategoryRepository);

    @ParameterizedTest
    @EnumSource(MasterStatus.class)
    @DisplayName("有効なルート分類と廃止済みの子分類を更新ロックなしで親ID・版・状態を保持して返す")
    void lookupById(MasterStatus status) {
        // Given
        UUID parentId = status == MasterStatus.ACTIVE ? null : UUID.fromString("0195f8ab-1234-7000-8000-000000000002");
        ProductCategory category = new ProductCategory(categoryId, "CAT01", "共通分類名", parentId, status, 3, Instant.EPOCH);
        Mockito.when(productCategoryRepository.findById(categoryId)).thenReturn(Optional.of(category));

        // When
        ProductCategory result = service.lookup(categoryId);

        // Then
        Assertions.assertThat(result).isEqualTo(category);
        Mockito.verify(productCategoryRepository).findById(categoryId);
        Mockito.verifyNoMoreInteractions(productCategoryRepository);
    }

    @Test
    @DisplayName("指定した共通分類が存在しない場合は商品マスタ共通の未検出例外を返す")
    void missingProductCategory() {
        // Given
        Mockito.when(productCategoryRepository.findById(categoryId)).thenReturn(Optional.empty());

        // When・Then
        Assertions.assertThatThrownBy(() -> service.lookup(categoryId))
                .isInstanceOf(ProductResourceNotFoundException.class);
    }

    @Test
    @DisplayName("DB障害は共通分類未検出に変換せず呼び出し元へ伝える")
    void databaseFailure() {
        // Given
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("unavailable");
        Mockito.when(productCategoryRepository.findById(categoryId)).thenThrow(failure);

        // When・Then
        Assertions.assertThatThrownBy(() -> service.lookup(categoryId)).isSameAs(failure);
    }
}
