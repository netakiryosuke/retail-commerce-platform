package com.netakiryosuke.core.infrastructure.repository;

import com.netakiryosuke.core.domain.entity.SaleDocument;
import com.netakiryosuke.core.domain.entity.SaleLine;
import com.netakiryosuke.core.domain.valueobject.CostSnapshot;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.PostingTime;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import com.netakiryosuke.core.infrastructure.dao.SaleDocumentDao;
import com.netakiryosuke.core.infrastructure.dto.SaleDocumentRow;
import com.netakiryosuke.core.infrastructure.dto.SaleLineRow;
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

class JdbcSaleDocumentRepositoryTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00.123456Z");
    private final SaleDocumentDao saleDocumentDao = Mockito.mock(SaleDocumentDao.class);
    private final JdbcSaleDocumentRepository repository = new JdbcSaleDocumentRepository(saleDocumentDao);

    @Test
    @DisplayName("固定原価と明細を含む物理行から売上伝票集約を復元する")
    void restoresDomain() {
        // Given
        LedgerAmounts amounts = new LedgerAmounts(2200, 1, 1999, 200, 2199);
        SaleLine line = new SaleLine(id(), UUID.randomUUID(), SaleLineType.PRODUCT,
                new ProductSnapshot(UUID.randomUUID(), UUID.randomUUID(), "試験商品", "分類"), 2,
                amounts, 1, 3, 1000, new CostSnapshot(UUID.randomUUID(), 7, 600));
        SaleDocument expected = SaleDocument.post(id(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                PostingTime.recorded(NOW, NOW), amounts, List.of(line));
        SaleDocumentRow row = new SaleDocumentRow(
                expected.id(), expected.orderId(), expected.sourceShipmentId(), expected.eventId(),
                expected.postingTime().businessDate(), NOW.atOffset(ZoneOffset.UTC), NOW.atOffset(ZoneOffset.UTC),
                2200, 1, 1999, 200, 2199,
                List.of(new SaleLineRow(
                        line.id(), line.sourceLineId(), "PRODUCT", line.product().skuId(),
                        line.product().commonCategoryId(), "分類", "試験商品", 2,
                        2200, 1, 1999, 200, 2199, 1, 3, 1000, 600,
                        line.cost().costVersionId(), 7L)));
        Mockito.when(saleDocumentDao.selectById(expected.id())).thenReturn(Optional.of(row));

        // When
        Optional<SaleDocument> result = repository.findById(expected.id());

        // Then
        Assertions.assertThat(result).contains(expected);
    }

    @Test
    @DisplayName("注文IDと元出荷IDの照合後に原価を固定した売上伝票集約を復元する")
    void restoresOriginalSale() {
        // Given
        LedgerAmounts amounts = new LedgerAmounts(2200, 1, 1999, 200, 2199);
        SaleLine line = new SaleLine(id(), UUID.randomUUID(), SaleLineType.PRODUCT,
                new ProductSnapshot(UUID.randomUUID(), UUID.randomUUID(), "試験商品", "分類"), 2,
                amounts, 1, 3, 1000, new CostSnapshot(UUID.randomUUID(), 7, 600));
        SaleDocument expected = SaleDocument.post(id(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                PostingTime.recorded(NOW, NOW), amounts, List.of(line));
        SaleDocumentRow row = new SaleDocumentRow(
                expected.id(), expected.orderId(), expected.sourceShipmentId(), expected.eventId(),
                expected.postingTime().businessDate(), NOW.atOffset(ZoneOffset.UTC), NOW.atOffset(ZoneOffset.UTC),
                2200, 1, 1999, 200, 2199,
                List.of(new SaleLineRow(
                        line.id(), line.sourceLineId(), "PRODUCT", line.product().skuId(),
                        line.product().commonCategoryId(), "分類", "試験商品", 2,
                        2200, 1, 1999, 200, 2199, 1, 3, 1000, 600,
                        line.cost().costVersionId(), 7L)));
        Mockito.when(saleDocumentDao.selectIdByOrderIdAndSourceShipmentId(expected.orderId(), expected.sourceShipmentId()))
                .thenReturn(Optional.of(expected.id()));
        Mockito.when(saleDocumentDao.selectById(expected.id())).thenReturn(Optional.of(row));

        // When
        Optional<SaleDocument> result = repository.findByOrderIdAndSourceShipmentId(expected.orderId(), expected.sourceShipmentId());

        // Then
        Assertions.assertThat(result).contains(expected);
        InOrder order = Mockito.inOrder(saleDocumentDao);
        order.verify(saleDocumentDao).selectIdByOrderIdAndSourceShipmentId(expected.orderId(), expected.sourceShipmentId());
        order.verify(saleDocumentDao).selectById(expected.id());
    }

    @Test
    @DisplayName("注文と出荷の組が存在しない場合は伝票を復元しない")
    void missingOriginalSale() {
        // Given
        UUID orderId = UUID.randomUUID();
        UUID sourceShipmentId = UUID.randomUUID();
        Mockito.when(saleDocumentDao.selectIdByOrderIdAndSourceShipmentId(orderId, sourceShipmentId))
                .thenReturn(Optional.empty());

        // When
        Optional<SaleDocument> result = repository.findByOrderIdAndSourceShipmentId(orderId, sourceShipmentId);

        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verify(saleDocumentDao, Mockito.never()).selectById(Mockito.any());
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
        LedgerAmounts amounts = new LedgerAmounts(2200, 1, 1999, 200, 2199);
        SaleLine line = new SaleLine(id(), UUID.randomUUID(), SaleLineType.PRODUCT,
                new ProductSnapshot(UUID.randomUUID(), UUID.randomUUID(), "試験商品", "分類"), 2,
                amounts, 1, 3, 1000, new CostSnapshot(UUID.randomUUID(), 7, 600));
        SaleDocument document = SaleDocument.post(id(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                PostingTime.recorded(NOW, NOW), amounts, List.of(line));
        SaleDocumentRow row = new SaleDocumentRow(
                document.id(), document.orderId(), document.sourceShipmentId(), document.eventId(),
                document.postingTime().businessDate(), NOW.atOffset(ZoneOffset.UTC), NOW.atOffset(ZoneOffset.UTC),
                2200, 1, 1999, 200, 2199,
                List.of(new SaleLineRow(
                        line.id(), line.sourceLineId(), "PRODUCT", line.product().skuId(),
                        line.product().commonCategoryId(), "分類", "試験商品", 2,
                        2200, 1, 1999, 200, 2199, 1, 3, 1000, 600,
                        line.cost().costVersionId(), 7L)));
        Mockito.when(saleDocumentDao.selectById(document.id())).thenReturn(Optional.of(row));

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
        LedgerAmounts amounts = new LedgerAmounts(2200, 1, 1999, 200, 2199);
        SaleLine line = new SaleLine(id(), UUID.randomUUID(), SaleLineType.PRODUCT,
                new ProductSnapshot(UUID.randomUUID(), UUID.randomUUID(), "試験商品", "分類"), 2,
                amounts, 1, 3, 1000, new CostSnapshot(UUID.randomUUID(), 7, 600));
        SaleDocument document = SaleDocument.post(id(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                PostingTime.recorded(NOW, NOW), amounts, List.of(line));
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
        LedgerAmounts amounts = new LedgerAmounts(2200, 1, 1999, 200, 2199);
        SaleLine line = new SaleLine(id(), UUID.randomUUID(), SaleLineType.PRODUCT,
                new ProductSnapshot(UUID.randomUUID(), UUID.randomUUID(), "試験商品", "分類"), 2,
                amounts, 1, 3, 1000, new CostSnapshot(UUID.randomUUID(), 7, 600));
        SaleDocument document = SaleDocument.post(id(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                PostingTime.recorded(NOW, NOW), amounts, List.of(line));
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
        LedgerAmounts amounts = new LedgerAmounts(2200, 1, 1999, 200, 2199);
        SaleLine line = new SaleLine(id(), UUID.randomUUID(), SaleLineType.PRODUCT,
                new ProductSnapshot(UUID.randomUUID(), UUID.randomUUID(), "試験商品", "分類"), 2,
                amounts, 1, 3, 1000, new CostSnapshot(UUID.randomUUID(), 7, 600));
        SaleDocument original = SaleDocument.post(id(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                PostingTime.recorded(NOW, NOW), amounts, List.of(line));
        SaleDocument invalid = new SaleDocument(UUID.randomUUID(), original.orderId(), original.sourceShipmentId(),
                original.eventId(), original.postingTime(), original.amounts(), original.lines());

        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> repository.save(invalid));
        Mockito.verifyNoInteractions(saleDocumentDao);
    }

    private static UUID id() {
        return new UUID(0x0195f8ab12347000L, UUID.randomUUID().getLeastSignificantBits());
    }
}
