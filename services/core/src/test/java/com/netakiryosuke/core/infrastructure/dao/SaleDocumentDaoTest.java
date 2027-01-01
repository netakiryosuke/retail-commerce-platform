package com.netakiryosuke.core.infrastructure.dao;

import com.netakiryosuke.core.domain.entity.SaleDocument;
import com.netakiryosuke.core.domain.entity.SaleLine;
import com.netakiryosuke.core.infrastructure.dao.SaleDocumentDao.SaleDocumentRow;
import com.netakiryosuke.core.support.SaleDocumentTestData;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.simple.JdbcClient;

class SaleDocumentDaoTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00.123456Z");
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec select = Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final JdbcClient.StatementSpec insertDocument = Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final JdbcClient.StatementSpec insertLine = Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final SaleDocumentDao saleDocumentDao = new SaleDocumentDao(jdbcClient);

    @Test
    @DisplayName("固定原価・税・ポイントを含む物理行を読み取る")
    void readsJoinedRows() throws Exception {
        // Given
        SaleDocument expected = SaleDocumentTestData.document(NOW);
        SaleLine line = expected.lines().getFirst();
        ResultSet rows = Mockito.mock(ResultSet.class);
        Mockito.when(rows.next()).thenReturn(true, false);
        Mockito.when(rows.getObject("document_id", UUID.class)).thenReturn(expected.id());
        Mockito.when(rows.getObject("order_id", UUID.class)).thenReturn(expected.orderId());
        Mockito.when(rows.getObject("source_shipment_id", UUID.class)).thenReturn(expected.sourceShipmentId());
        Mockito.when(rows.getObject("event_id", UUID.class)).thenReturn(expected.eventId());
        Mockito.when(rows.getObject("business_date", LocalDate.class)).thenReturn(expected.postingTime().businessDate());
        Mockito.when(rows.getObject("occurred_at", OffsetDateTime.class)).thenReturn(NOW.atOffset(ZoneOffset.UTC));
        Mockito.when(rows.getObject("posted_at", OffsetDateTime.class)).thenReturn(NOW.atOffset(ZoneOffset.UTC));
        Mockito.when(rows.getLong("document_gross")).thenReturn(line.amounts().grossAmount());
        Mockito.when(rows.getLong("document_discount")).thenReturn(line.amounts().discountAmount());
        Mockito.when(rows.getLong("document_net")).thenReturn(line.amounts().netAmount());
        Mockito.when(rows.getLong("document_tax")).thenReturn(line.amounts().taxAmount());
        Mockito.when(rows.getLong("card_amount")).thenReturn(line.amounts().chargeAmount());
        Mockito.when(rows.getObject("id", UUID.class)).thenReturn(line.id());
        Mockito.when(rows.getObject("source_line_id", UUID.class)).thenReturn(line.sourceLineId());
        Mockito.when(rows.getString("line_type")).thenReturn(line.lineType().name());
        Mockito.when(rows.getObject("sku_id", UUID.class)).thenReturn(line.product().skuId());
        Mockito.when(rows.getObject("common_category_id", UUID.class)).thenReturn(line.product().commonCategoryId());
        Mockito.when(rows.getString("sku_name")).thenReturn(line.product().skuName());
        Mockito.when(rows.getString("category_name")).thenReturn(line.product().categoryName());
        Mockito.when(rows.getObject("cost_version_id", UUID.class)).thenReturn(line.cost().costVersionId());
        Mockito.when(rows.getObject("cost_version", Long.class)).thenReturn(line.cost().costVersion());
        Mockito.when(rows.getLong("unit_cost")).thenReturn(line.cost().unitCost());
        Mockito.when(rows.getLong("quantity")).thenReturn(line.quantity());
        Mockito.when(rows.getLong("gross_amount")).thenReturn(line.amounts().grossAmount());
        Mockito.when(rows.getLong("discount_amount")).thenReturn(line.amounts().discountAmount());
        Mockito.when(rows.getLong("net_amount")).thenReturn(line.amounts().netAmount());
        Mockito.when(rows.getLong("tax_amount")).thenReturn(line.amounts().taxAmount());
        Mockito.when(rows.getLong("charge_amount")).thenReturn(line.amounts().chargeAmount());
        Mockito.when(rows.getLong("used_points")).thenReturn(line.usedPoints());
        Mockito.when(rows.getLong("earned_points")).thenReturn(line.earnedPoints());
        Mockito.when(rows.getInt("tax_rate_basis_points")).thenReturn(line.taxRateBasisPoints());
        Mockito.when(jdbcClient.sql(Mockito.contains("FROM core.sale_documents"))).thenReturn(select);
        Mockito.when(select.query(Mockito.<ResultSetExtractor<Optional<SaleDocumentRow>>>any()))
                .thenAnswer(invocation -> {
                    ResultSetExtractor<Optional<SaleDocumentRow>> mapper = invocation.getArgument(0);
                    return mapper.extractData(rows);
                });

        // When
        Optional<SaleDocumentRow> result = saleDocumentDao.selectById(expected.id());

        // Then
        Assertions.assertThat(result).contains(SaleDocumentTestData.row(expected));
        Mockito.verify(select).param("id", expected.id());
    }

    @Test
    @DisplayName("該当伝票なしは空結果を返す")
    void missingDocument() throws Exception {
        // Given
        UUID id = UUID.randomUUID();
        ResultSet rows = Mockito.mock(ResultSet.class);
        Mockito.when(rows.next()).thenReturn(false);
        Mockito.when(jdbcClient.sql(Mockito.contains("FROM core.sale_documents"))).thenReturn(select);
        Mockito.when(select.query(Mockito.<ResultSetExtractor<Optional<SaleDocumentRow>>>any()))
                .thenAnswer(invocation -> {
                    ResultSetExtractor<Optional<SaleDocumentRow>> mapper = invocation.getArgument(0);
                    return mapper.extractData(rows);
                });

        // When
        Optional<SaleDocumentRow> result = saleDocumentDao.selectById(id);

        // Then
        Assertions.assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("元受信照合と固定原価を束縛し伝票・明細を一件ずつ追加する")
    void insertsDocumentAndLine() {
        // Given
        SaleDocument document = SaleDocumentTestData.document(NOW);
        SaleLine line = document.lines().getFirst();
        Mockito.when(jdbcClient.sql(Mockito.contains("INSERT INTO core.sale_documents"))).thenReturn(insertDocument);
        Mockito.when(jdbcClient.sql(Mockito.contains("INSERT INTO core.sale_lines"))).thenReturn(insertLine);
        Mockito.when(insertDocument.update()).thenReturn(1);
        Mockito.when(insertLine.update()).thenReturn(1);

        // When
        saleDocumentDao.insertDocument(document);
        saleDocumentDao.insertLine(document.id(), line);

        // Then
        Mockito.verify(insertDocument).param("eventId", document.eventId());
        Mockito.verify(insertDocument).param("orderId", document.orderId());
        Mockito.verify(insertDocument).param("charge", document.amounts().chargeAmount());
        Mockito.verify(insertLine).param("documentId", document.id());
        Mockito.verify(insertLine).param("sourceId", line.sourceLineId());
        Mockito.verify(insertLine).param("costId", line.cost().costVersionId());
        Mockito.verify(insertLine).param("costVersion", line.cost().costVersion());
        Mockito.verify(insertLine).param("unitCost", line.cost().unitCost());
        Mockito.verify(insertLine).param("earnedPoints", line.earnedPoints());
        Mockito.verify(insertDocument).update();
        Mockito.verify(insertLine).update();
    }

    @Test
    @DisplayName("同一注文の出荷受信がなく伝票追加がゼロ件なら拒否する")
    void rejectsNoDocumentInserted() {
        // Given
        SaleDocument document = SaleDocumentTestData.document(NOW);
        Mockito.when(jdbcClient.sql(Mockito.contains("INSERT INTO core.sale_documents"))).thenReturn(insertDocument);
        Mockito.when(insertDocument.update()).thenReturn(0);

        // When・Then
        Assertions.assertThatThrownBy(() -> saleDocumentDao.insertDocument(document)).isInstanceOf(IllegalStateException.class);
        Mockito.verify(jdbcClient, Mockito.never()).sql(Mockito.contains("INSERT INTO core.sale_lines"));
    }

    @Test
    @DisplayName("明細の更新件数が一件でなければ成功扱いしない")
    void rejectsUnexpectedLineCount() {
        // Given
        SaleDocument document = SaleDocumentTestData.document(NOW);
        Mockito.when(jdbcClient.sql(Mockito.contains("INSERT INTO core.sale_lines"))).thenReturn(insertLine);
        Mockito.when(insertLine.update()).thenReturn(0);

        // When・Then
        Assertions.assertThatThrownBy(() -> saleDocumentDao.insertLine(document.id(), document.lines().getFirst()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("DBの時刻精度を超える値を黙って丸めない")
    void rejectsTimestampPrecision() {
        // Given
        SaleDocument document = SaleDocumentTestData.document(NOW.plusNanos(1));
        Mockito.when(jdbcClient.sql(Mockito.contains("INSERT INTO core.sale_documents"))).thenReturn(insertDocument);

        // When・Then
        Assertions.assertThatThrownBy(() -> saleDocumentDao.insertDocument(document)).isInstanceOf(IllegalArgumentException.class);
        Mockito.verify(insertDocument, Mockito.never()).update();
    }

}
