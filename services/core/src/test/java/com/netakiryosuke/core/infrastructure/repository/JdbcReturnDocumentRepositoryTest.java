package com.netakiryosuke.core.infrastructure.repository;

import com.netakiryosuke.core.domain.entity.ReturnDocument;
import com.netakiryosuke.core.domain.entity.SaleDocument;
import com.netakiryosuke.core.infrastructure.dao.ReturnDocumentDao;
import com.netakiryosuke.core.support.CoreReturnFixture;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

class JdbcReturnDocumentRepositoryTest {
    private final ReturnDocumentDao returnDocumentDao = Mockito.mock(ReturnDocumentDao.class);
    private final JdbcReturnDocumentRepository repository = new JdbcReturnDocumentRepository(returnDocumentDao);

    @Test
    @DisplayName("元出荷・元明細と赤伝の固定金額・返品損失を復元する")
    void restoresReturn() {
        // Given
        SaleDocument sale = CoreReturnFixture.sale();
        ReturnDocument expected = CoreReturnFixture.first(sale);
        Mockito.when(returnDocumentDao.selectById(expected.id())).thenReturn(Optional.of(CoreReturnFixture.row(expected)));

        // When
        Optional<ReturnDocument> result = repository.findById(expected.id());

        // Then
        Assertions.assertThat(result).contains(expected);
    }

    @Test
    @DisplayName("注文IDと元返品IDで一致した赤伝を通常復元する")
    void restoresReturnByBusinessIdentifiers() {
        // Given
        ReturnDocument expected = CoreReturnFixture.first(CoreReturnFixture.sale());
        Mockito.when(returnDocumentDao.selectIdByOrderIdAndSourceReturnId(
                expected.orderId(), expected.sourceReturnId())).thenReturn(Optional.of(expected.id()));
        Mockito.when(returnDocumentDao.selectById(expected.id())).thenReturn(Optional.of(CoreReturnFixture.row(expected)));

        // When
        Optional<ReturnDocument> result = repository.findByOrderIdAndSourceReturnId(
                expected.orderId(), expected.sourceReturnId());

        // Then
        Assertions.assertThat(result).contains(expected);
        InOrder order = Mockito.inOrder(returnDocumentDao);
        order.verify(returnDocumentDao).selectIdByOrderIdAndSourceReturnId(expected.orderId(), expected.sourceReturnId());
        order.verify(returnDocumentDao).selectById(expected.id());
    }

    @Test
    @DisplayName("注文と元返品の一致がなければ通常復元を行わない")
    void returnsEmptyForUnknownBusinessIdentifiers() {
        // Given
        UUID orderId = UUID.randomUUID();
        UUID sourceReturnId = UUID.randomUUID();
        Mockito.when(returnDocumentDao.selectIdByOrderIdAndSourceReturnId(orderId, sourceReturnId))
                .thenReturn(Optional.empty());

        // When
        Optional<ReturnDocument> result = repository.findByOrderIdAndSourceReturnId(orderId, sourceReturnId);

        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verify(returnDocumentDao, Mockito.never()).selectById(Mockito.any());
    }

    @Test
    @DisplayName("元売上明細をロックしてから既済返品を順序通り復元する")
    void locksBeforeReadingHistory() {
        // Given
        SaleDocument sale = CoreReturnFixture.sale();
        ReturnDocument first = CoreReturnFixture.first(sale);
        ReturnDocument second = CoreReturnFixture.second(sale, first);
        Mockito.when(returnDocumentDao.selectBySaleDocumentId(sale.id()))
                .thenReturn(List.of(CoreReturnFixture.row(first), CoreReturnFixture.row(second)));

        // When
        List<ReturnDocument> previous = repository.findBySaleDocumentIdForUpdate(sale.id());

        // Then
        Assertions.assertThat(previous).containsExactly(first, second);
        InOrder order = Mockito.inOrder(returnDocumentDao);
        order.verify(returnDocumentDao).lockOriginalSaleLines(sale.id());
        order.verify(returnDocumentDao).selectBySaleDocumentId(sale.id());
    }

    @Test
    @DisplayName("同一変更TX用の赤伝・明細を保存し再取得する")
    void savesAndReloads() {
        // Given
        SaleDocument sale = CoreReturnFixture.sale();
        ReturnDocument document = CoreReturnFixture.first(sale);
        Mockito.when(returnDocumentDao.selectById(document.id())).thenReturn(Optional.of(CoreReturnFixture.row(document)));

        // When
        ReturnDocument saved = repository.save(document);

        // Then
        Assertions.assertThat(saved).isEqualTo(document);
        InOrder order = Mockito.inOrder(returnDocumentDao);
        order.verify(returnDocumentDao).lockOriginalSaleLines(sale.id());
        order.verify(returnDocumentDao).insertDocument(document);
        order.verify(returnDocumentDao).insertLine(document.id(), document.lines().getFirst());
        order.verify(returnDocumentDao).selectById(document.id());
    }

    @Test
    @DisplayName("伝票追加が失敗した場合に明細追加や成功結果を返さない")
    void rejectsFailedInsert() {
        // Given
        ReturnDocument document = CoreReturnFixture.first(CoreReturnFixture.sale());
        Mockito.doThrow(new IllegalStateException("fixture conflict")).when(returnDocumentDao).insertDocument(document);

        // When・Then
        Assertions.assertThatThrownBy(() -> repository.save(document)).isInstanceOf(IllegalStateException.class);
        Mockito.verify(returnDocumentDao, Mockito.never()).insertLine(Mockito.any(), Mockito.any());
        Mockito.verify(returnDocumentDao, Mockito.never()).selectById(Mockito.any());
    }

    @Test
    @DisplayName("新規赤伝IDがUUIDv7でない場合は永続化しない")
    void rejectsInvalidGeneratedId() {
        // Given
        ReturnDocument valid = CoreReturnFixture.first(CoreReturnFixture.sale());
        ReturnDocument invalid = new ReturnDocument(UUID.randomUUID(), valid.saleDocumentId(), valid.orderId(),
                valid.originalShipmentId(), valid.sourceReturnId(), valid.eventId(), valid.postingTime(),
                valid.signedAmounts(), valid.lines());

        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> repository.save(invalid));
        Mockito.verifyNoInteractions(returnDocumentDao);
    }
}
