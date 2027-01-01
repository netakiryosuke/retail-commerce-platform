package com.netakiryosuke.core.infrastructure.repository;

import com.netakiryosuke.core.domain.entity.SaleDocument;
import com.netakiryosuke.core.domain.entity.SaleLine;
import com.netakiryosuke.core.infrastructure.dao.SaleDocumentDao;
import com.netakiryosuke.core.support.SaleDocumentTestData;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

class JdbcSaleDocumentRepositoryTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00.123456Z");
    private final SaleDocumentDao saleDocumentDao = Mockito.mock(SaleDocumentDao.class);
    private final JdbcSaleDocumentRepository repository = new JdbcSaleDocumentRepository(saleDocumentDao);

    @Test
    @DisplayName("固定原価と明細を含む物理行から売上伝票集約を復元する")
    void restoresDomain() {
        // Given
        SaleDocument expected = SaleDocumentTestData.document(NOW);
        Mockito.when(saleDocumentDao.selectById(expected.id())).thenReturn(Optional.of(SaleDocumentTestData.row(expected)));

        // When
        Optional<SaleDocument> result = repository.findById(expected.id());

        // Then
        Assertions.assertThat(result).contains(expected);
    }

    @Test
    @DisplayName("物理行がない場合は空結果を返す")
    void missingDocument() {
        // Given
        UUID id = UUID.randomUUID();
        Mockito.when(saleDocumentDao.selectById(id)).thenReturn(Optional.empty());

        // When
        Optional<SaleDocument> result = repository.findById(id);

        // Then
        Assertions.assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("伝票・明細を順に保存して読み直した集約を返す")
    void savesAndReloads() {
        // Given
        SaleDocument document = SaleDocumentTestData.document(NOW);
        SaleLine line = document.lines().getFirst();
        Mockito.when(saleDocumentDao.selectById(document.id())).thenReturn(Optional.of(SaleDocumentTestData.row(document)));

        // When
        SaleDocument saved = repository.save(document);

        // Then
        Assertions.assertThat(saved).isEqualTo(document);
        InOrder order = Mockito.inOrder(saleDocumentDao);
        order.verify(saleDocumentDao).insertDocument(document);
        order.verify(saleDocumentDao).insertLine(document.id(), line);
        order.verify(saleDocumentDao).selectById(document.id());
    }

    @Test
    @DisplayName("伝票の追加が失敗した場合は明細追加と再取得を行わない")
    void rejectsFailedDocumentInsert() {
        // Given
        SaleDocument document = SaleDocumentTestData.document(NOW);
        Mockito.doThrow(new IllegalStateException("fixture conflict")).when(saleDocumentDao).insertDocument(document);

        // When・Then
        Assertions.assertThatThrownBy(() -> repository.save(document)).isInstanceOf(IllegalStateException.class);
        Mockito.verify(saleDocumentDao, Mockito.never()).insertLine(Mockito.any(), Mockito.any());
        Mockito.verify(saleDocumentDao, Mockito.never()).selectById(Mockito.any());
    }

    @Test
    @DisplayName("明細の追加が失敗した場合は成功結果を再取得しない")
    void rejectsFailedLineInsert() {
        // Given
        SaleDocument document = SaleDocumentTestData.document(NOW);
        Mockito.doThrow(new IllegalStateException("fixture conflict")).when(saleDocumentDao)
                .insertLine(document.id(), document.lines().getFirst());

        // When・Then
        Assertions.assertThatThrownBy(() -> repository.save(document)).isInstanceOf(IllegalStateException.class);
        Mockito.verify(saleDocumentDao, Mockito.never()).selectById(Mockito.any());
    }

    @Test
    @DisplayName("新規売上伝票の正本IDが不正なら永続化を開始しない")
    void rejectsInvalidGeneratedId() {
        // Given
        SaleDocument original = SaleDocumentTestData.document(NOW);
        SaleDocument invalid = new SaleDocument(UUID.randomUUID(), original.orderId(), original.sourceShipmentId(),
                original.eventId(), original.postingTime(), original.amounts(), original.lines());

        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> repository.save(invalid));
        Mockito.verifyNoInteractions(saleDocumentDao);
    }
}
