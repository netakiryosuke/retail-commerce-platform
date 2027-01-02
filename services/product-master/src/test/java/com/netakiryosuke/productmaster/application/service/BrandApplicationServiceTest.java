package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.Brand;
import com.netakiryosuke.productmaster.domain.repository.BrandRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mockito;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

class BrandApplicationServiceTest {
    private final UUID brandId = UUID.fromString("0195f8ab-1234-7000-8000-000000000001");
    private final BrandRepository brandRepository = Mockito.mock(BrandRepository.class);
    private final BrandApplicationService service = new BrandApplicationService(brandRepository);

    @Test
    @DisplayName("ブランド条件とページをそのままRepositoryに渡しDomainのページを返す")
    void searchesBrands() {
        // Given
        Brand brand = new Brand(brandId, "BR01", "ブランド名", MasterStatus.RETIRED, 3, Instant.EPOCH);
        PageRequest pageable = PageRequest.of(1, 2);
        Page<Brand> expected = new PageImpl<>(List.of(brand), pageable, 3);
        Mockito.when(brandRepository.findByCodeAndNameContainingAndStatus(null, "ブランド", MasterStatus.RETIRED, pageable))
                .thenReturn(expected);

        // When
        Page<Brand> result = service.search(null, "ブランド", MasterStatus.RETIRED, pageable);

        // Then
        Assertions.assertThat(result).isSameAs(expected);
        Mockito.verify(brandRepository).findByCodeAndNameContainingAndStatus(null, "ブランド", MasterStatus.RETIRED, pageable);
        Mockito.verifyNoMoreInteractions(brandRepository);
    }

    @ParameterizedTest
    @EnumSource(MasterStatus.class)
    @DisplayName("有効・廃止いずれのブランドも更新ロックを取らずに版と状態を保持して返す")
    void lookupById(MasterStatus status) {
        // Given
        Brand brand = new Brand(brandId, "BR01", "ブランド名", status, 3, Instant.EPOCH);
        Mockito.when(brandRepository.findById(brandId)).thenReturn(Optional.of(brand));

        // When
        Brand result = service.lookup(brandId);

        // Then
        Assertions.assertThat(result).isEqualTo(brand);
        Mockito.verify(brandRepository).findById(brandId);
        Mockito.verifyNoMoreInteractions(brandRepository);
    }

    @Test
    @DisplayName("指定したブランドが存在しない場合は商品マスタ共通の未検出例外を返す")
    void missingBrand() {
        // Given
        Mockito.when(brandRepository.findById(brandId)).thenReturn(Optional.empty());

        // When・Then
        Assertions.assertThatThrownBy(() -> service.lookup(brandId))
                .isInstanceOf(ProductResourceNotFoundException.class);
    }

    @Test
    @DisplayName("DB障害はブランド未検出に変換せず呼び出し元へ伝える")
    void databaseFailure() {
        // Given
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("unavailable");
        Mockito.when(brandRepository.findById(brandId)).thenThrow(failure);

        // When・Then
        Assertions.assertThatThrownBy(() -> service.lookup(brandId)).isSameAs(failure);
    }
}
