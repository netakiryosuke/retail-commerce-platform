package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.TaxClassification;
import com.netakiryosuke.productmaster.domain.repository.TaxClassificationRepository;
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

class TaxApplicationServiceTest {
    private final UUID taxClassificationId = UUID.fromString("0195f8ab-1234-7000-8000-000000000001");
    private final TaxClassificationRepository taxClassificationRepository = Mockito.mock(TaxClassificationRepository.class);
    private final TaxApplicationService service = new TaxApplicationService(taxClassificationRepository);

    @ParameterizedTest
    @EnumSource(MasterStatus.class)
    @DisplayName("有効・廃止いずれの税分類も更新ロックを取らずに版と状態を保持して返す")
    void lookupById(MasterStatus status) {
        // Given
        TaxClassification taxClassification = new TaxClassification(taxClassificationId, "TAX01", "税分類名", status, 3, Instant.EPOCH);
        Mockito.when(taxClassificationRepository.findById(taxClassificationId)).thenReturn(Optional.of(taxClassification));

        // When
        TaxClassification result = service.lookupClassification(taxClassificationId);

        // Then
        Assertions.assertThat(result).isEqualTo(taxClassification);
        Mockito.verify(taxClassificationRepository).findById(taxClassificationId);
        Mockito.verifyNoMoreInteractions(taxClassificationRepository);
    }

    @Test
    @DisplayName("指定した税分類が存在しない場合は商品マスタ共通の未検出例外を返す")
    void missingTaxClassification() {
        // Given
        Mockito.when(taxClassificationRepository.findById(taxClassificationId)).thenReturn(Optional.empty());

        // When・Then
        Assertions.assertThatThrownBy(() -> service.lookupClassification(taxClassificationId))
                .isInstanceOf(ProductResourceNotFoundException.class);
    }

    @Test
    @DisplayName("DB障害は税分類未検出に変換せず呼び出し元へ伝える")
    void databaseFailure() {
        // Given
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("unavailable");
        Mockito.when(taxClassificationRepository.findById(taxClassificationId)).thenThrow(failure);

        // When・Then
        Assertions.assertThatThrownBy(() -> service.lookupClassification(taxClassificationId)).isSameAs(failure);
    }
}
