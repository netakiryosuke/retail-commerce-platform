package com.netakiryosuke.core.infrastructure.repository;

import com.netakiryosuke.core.domain.entity.ReturnDocument;
import com.netakiryosuke.core.domain.entity.ReturnLine;
import com.netakiryosuke.core.domain.entity.SaleDocument;
import com.netakiryosuke.core.domain.entity.SaleLine;
import com.netakiryosuke.core.domain.repository.SaleDocumentRepository;
import com.netakiryosuke.core.domain.valueobject.CostSnapshot;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.PostingTime;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

class JdbcReturnDocumentRepositoryTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00.123456Z");
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final SaleDocumentRepository saleRepository = Mockito.mock(SaleDocumentRepository.class);
    private final JdbcClient.StatementSpec lock = statement();
    private final JdbcClient.StatementSpec sequence = statement();
    private final JdbcClient.StatementSpec scope = statement();
    private final JdbcClient.StatementSpec later = statement();
    private final JdbcClient.StatementSpec prior = statement();
    private final JdbcClient.StatementSpec select = statement();
    private final JdbcClient.StatementSpec insertDocument = statement();
    private final JdbcClient.StatementSpec insertLine = statement();
    private final JdbcClient.MappedQuerySpec<UUID> lockQuery = Mockito.mock();
    private final JdbcClient.MappedQuerySpec<Long> sequenceQuery = Mockito.mock();
    private final JdbcClient.MappedQuerySpec<Boolean> scopeQuery = Mockito.mock();
    private final JdbcClient.MappedQuerySpec<Boolean> laterQuery = Mockito.mock();
    private final JdbcClient.MappedQuerySpec<Optional<UUID>> priorQuery = Mockito.mock();
    private final JdbcReturnDocumentRepository repository = new JdbcReturnDocumentRepository(jdbcClient, saleRepository);

    @Test
    @DisplayName("固定原価・元売上明細参照と符号付き金額を復元する")
    void restoresDomain() throws Exception {
        // Given
        SaleDocument sale = sale();
        ReturnDocument expected = returned(sale);
        ReturnLine line = expected.lines().getFirst();
        ResultSet rows = Mockito.mock(ResultSet.class);
        Mockito.when(rows.next()).thenReturn(true, false);
        Mockito.when(rows.getObject("document_id", UUID.class)).thenReturn(expected.id());
        Mockito.when(rows.getObject("sale_document_id", UUID.class)).thenReturn(sale.id());
        Mockito.when(rows.getObject("order_id", UUID.class)).thenReturn(sale.orderId());
        Mockito.when(rows.getObject("source_shipment_id", UUID.class)).thenReturn(sale.sourceShipmentId());
        Mockito.when(rows.getObject("source_return_id", UUID.class)).thenReturn(expected.sourceReturnId());
        Mockito.when(rows.getObject("event_id", UUID.class)).thenReturn(expected.eventId());
        Mockito.when(rows.getObject("business_date", LocalDate.class)).thenReturn(expected.postingTime().businessDate());
        Mockito.when(rows.getObject("occurred_at", OffsetDateTime.class))
                .thenReturn(expected.postingTime().occurredAt().atOffset(ZoneOffset.UTC));
        Mockito.when(rows.getObject("posted_at", OffsetDateTime.class))
                .thenReturn(expected.postingTime().postedAt().atOffset(ZoneOffset.UTC));
        Mockito.when(rows.getLong("gross_amount")).thenReturn(line.signedAmounts().grossAmount());
        Mockito.when(rows.getLong("discount_amount")).thenReturn(line.signedAmounts().discountAmount());
        Mockito.when(rows.getLong("net_amount")).thenReturn(line.signedAmounts().netAmount());
        Mockito.when(rows.getLong("tax_amount")).thenReturn(line.signedAmounts().taxAmount());
        Mockito.when(rows.getLong("card_amount")).thenReturn(line.signedAmounts().chargeAmount());
        Mockito.when(rows.getObject("id", UUID.class)).thenReturn(line.id());
        Mockito.when(rows.getObject("sale_line_id", UUID.class)).thenReturn(line.saleLineId());
        Mockito.when(rows.getObject("original_sale_id", UUID.class)).thenReturn(sale.id());
        Mockito.when(rows.getObject("source_line_id", UUID.class)).thenReturn(line.originalLineId());
        Mockito.when(rows.getString("line_type")).thenReturn(line.lineType().name());
        Mockito.when(rows.getInt("tax_rate_basis_points")).thenReturn(line.taxRateBasisPoints());
        Mockito.when(rows.getLong("signed_quantity")).thenReturn(line.signedQuantity());
        Mockito.when(rows.getLong("resellable_quantity")).thenReturn(line.resellableQuantity());
        Mockito.when(rows.getLong("signed_gross_amount")).thenReturn(line.signedAmounts().grossAmount());
        Mockito.when(rows.getLong("signed_discount_amount")).thenReturn(line.signedAmounts().discountAmount());
        Mockito.when(rows.getLong("signed_net_amount")).thenReturn(line.signedAmounts().netAmount());
        Mockito.when(rows.getLong("signed_tax_amount")).thenReturn(line.signedAmounts().taxAmount());
        Mockito.when(rows.getLong("signed_charge_amount")).thenReturn(line.signedAmounts().chargeAmount());
        Mockito.when(rows.getLong("signed_cost_amount")).thenReturn(line.signedCostAmount());
        Mockito.when(rows.getLong("used_points_returned")).thenReturn(line.usedPointsReturned());
        Mockito.when(rows.getLong("earned_points_revoked")).thenReturn(line.earnedPointsRevoked());
        Mockito.when(rows.getLong("return_loss")).thenReturn(line.returnLoss());
        stubReadScope(sale);
        Mockito.when(jdbcClient.sql(Mockito.contains("return_documents.id AS document_id"))).thenReturn(select);
        Mockito.when(select.query(Mockito.<ResultSetExtractor<Optional<ReturnDocument>>>any()))
                .thenAnswer(invocation -> {
                    ResultSetExtractor<Optional<ReturnDocument>> mapper = invocation.getArgument(0);
                    return mapper.extractData(rows);
                });

        // When
        Optional<ReturnDocument> result = repository.findById(expected.id());

        // Then
        Assertions.assertThat(result).contains(expected);
        Mockito.verify(select).param("id", expected.id());
        Mockito.verify(sequence).param("eventId", expected.eventId());
        Mockito.verify(sequence).param("shipmentEventId", sale.eventId());
    }

    @Test
    @DisplayName("元売上ロックと金融通番照合の後に赤伝と固定配賦を追加する")
    void insertsReturn() {
        // Given
        SaleDocument sale = sale();
        ReturnDocument document = returned(sale);
        ReturnLine line = document.lines().getFirst();
        stubWriteScope(sale);
        Mockito.when(jdbcClient.sql(Mockito.contains("INSERT INTO core.return_documents"))).thenReturn(insertDocument);
        Mockito.when(jdbcClient.sql(Mockito.contains("INSERT INTO core.return_lines"))).thenReturn(insertLine);
        Mockito.when(jdbcClient.sql(Mockito.contains("return_documents.id AS document_id"))).thenReturn(select);
        Mockito.when(insertDocument.update()).thenReturn(1);
        Mockito.when(insertLine.update()).thenReturn(1);
        Mockito.when(select.query(Mockito.<ResultSetExtractor<Optional<ReturnDocument>>>any()))
                .thenReturn(Optional.of(document));

        // When
        ReturnDocument result = repository.save(document);

        // Then
        Assertions.assertThat(result).isEqualTo(document);
        Mockito.verify(lock).param("saleId", sale.id());
        Mockito.verify(insertDocument).param("eventId", document.eventId());
        Mockito.verify(insertDocument).param("saleId", sale.id());
        Mockito.verify(insertLine).param("saleLineId", line.saleLineId());
        Mockito.verify(insertLine).param("quantity", line.signedQuantity());
        Mockito.verify(insertLine).param("cost", line.signedCostAmount());
        Mockito.verify(insertLine).param("earnedPoints", line.earnedPointsRevoked());
        Mockito.verify(insertLine).param("loss", line.returnLoss());
        InOrder order = Mockito.inOrder(jdbcClient);
        order.verify(jdbcClient).sql(Mockito.contains("FOR UPDATE"));
        order.verify(jdbcClient, Mockito.calls(1)).sql(Mockito.contains("ORDER BY inbound_events.order_sequence"));
        order.verify(jdbcClient).sql(Mockito.contains("INSERT INTO core.return_documents"));
    }

    @Test
    @DisplayName("元出荷に対応する金融返品の取込記録がなければ保存しない")
    void rejectsUnmatchedInbound() {
        // Given
        SaleDocument sale = sale();
        ReturnDocument document = returned(sale);
        stubWriteScope(sale);
        Mockito.when(sequenceQuery.optional()).thenReturn(Optional.empty());

        // When・Then
        Assertions.assertThatThrownBy(() -> repository.save(document)).isInstanceOf(IllegalStateException.class);
        Mockito.verify(jdbcClient, Mockito.never()).sql(Mockito.contains("INSERT INTO core.return_documents"));
    }

    @Test
    @DisplayName("既存返品に不整合な取込があれば累積から除外せず拒否する")
    void rejectsCorruptScope() {
        // Given
        SaleDocument sale = sale();
        ReturnDocument document = returned(sale);
        stubWriteScope(sale);
        Mockito.when(scopeQuery.single()).thenReturn(true);

        // When・Then
        Assertions.assertThatThrownBy(() -> repository.save(document))
                .isInstanceOf(IllegalStateException.class).hasMessage("Stored return event does not match original sale");
        Mockito.verify(jdbcClient, Mockito.never()).sql(Mockito.contains("INSERT INTO core.return_documents"));
    }

    @Test
    @DisplayName("先行返品の伝票が未計上なら後続を保存しない")
    void rejectsMissingPrior() {
        // Given
        SaleDocument sale = sale();
        ReturnDocument document = returned(sale);
        stubWriteScope(sale);
        Mockito.when(priorQuery.list()).thenReturn(List.of(Optional.empty()));

        // When・Then
        Assertions.assertThatThrownBy(() -> repository.save(document))
                .isInstanceOf(IllegalStateException.class).hasMessage("Prior return event has no matching document");
        Mockito.verify(jdbcClient, Mockito.never()).sql(Mockito.contains("INSERT INTO core.return_documents"));
    }

    @Test
    @DisplayName("更新件数が一件でない明細を成功扱いしない")
    void rejectsUnexpectedLineCount() {
        // Given
        SaleDocument sale = sale();
        ReturnDocument document = returned(sale);
        stubWriteScope(sale);
        Mockito.when(jdbcClient.sql(Mockito.contains("INSERT INTO core.return_documents"))).thenReturn(insertDocument);
        Mockito.when(jdbcClient.sql(Mockito.contains("INSERT INTO core.return_lines"))).thenReturn(insertLine);
        Mockito.when(insertDocument.update()).thenReturn(1);
        Mockito.when(insertLine.update()).thenReturn(0);

        // When・Then
        Assertions.assertThatThrownBy(() -> repository.save(document)).isInstanceOf(IllegalStateException.class);
        Mockito.verify(jdbcClient, Mockito.never()).sql(Mockito.contains("return_documents.id AS document_id"));
    }

    private void stubReadScope(SaleDocument sale) {
        Mockito.when(saleRepository.findById(sale.id())).thenReturn(Optional.of(sale));
        Mockito.when(jdbcClient.sql(Mockito.contains("SELECT return_event.order_sequence"))).thenReturn(sequence);
        Mockito.when(sequence.query(Long.class)).thenReturn(sequenceQuery);
        Mockito.when(sequenceQuery.optional()).thenReturn(Optional.of(3L));
        Mockito.when(jdbcClient.sql(Mockito.contains("AND NOT EXISTS"))).thenReturn(scope);
        Mockito.when(scope.query(Boolean.class)).thenReturn(scopeQuery);
        Mockito.when(scopeQuery.single()).thenReturn(false);
        Mockito.when(jdbcClient.sql(Mockito.contains("ORDER BY inbound_events.order_sequence"))).thenReturn(prior);
        Mockito.when(prior.query(Mockito.<RowMapper<Optional<UUID>>>any())).thenReturn(priorQuery);
        Mockito.when(priorQuery.list()).thenReturn(List.of());
    }

    private void stubWriteScope(SaleDocument sale) {
        stubReadScope(sale);
        Mockito.when(jdbcClient.sql(Mockito.contains("FOR UPDATE"))).thenReturn(lock);
        Mockito.when(lock.query(UUID.class)).thenReturn(lockQuery);
        Mockito.when(lockQuery.optional()).thenReturn(Optional.of(sale.id()));
        Mockito.when(jdbcClient.sql(Mockito.contains(">= :sequence"))).thenReturn(later);
        Mockito.when(later.query(Boolean.class)).thenReturn(laterQuery);
        Mockito.when(laterQuery.single()).thenReturn(false);
    }

    private static JdbcClient.StatementSpec statement() {
        return Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    }

    private static SaleDocument sale() {
        LedgerAmounts amounts = new LedgerAmounts(2200, 1, 1999, 200, 2199);
        SaleLine line = new SaleLine(id(), UUID.randomUUID(), SaleLineType.PRODUCT,
                new ProductSnapshot(UUID.randomUUID(), UUID.randomUUID(), "試験商品", "分類"), 2,
                amounts, 1, 3, 1000, new CostSnapshot(UUID.randomUUID(), 7, 600));
        return SaleDocument.post(id(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                PostingTime.recorded(NOW, NOW), amounts, List.of(line));
    }

    private static ReturnDocument returned(SaleDocument sale) {
        ReturnLine line = ReturnLine.reverse(id(), sale.lines().getFirst(), 1, 0,
                new LedgerAmounts(1100, 1, 999, 100, 1099), 1, 2);
        return new ReturnDocument(id(), sale.id(), sale.orderId(), sale.sourceShipmentId(), UUID.randomUUID(),
                UUID.randomUUID(), PostingTime.recorded(NOW.plusSeconds(10), NOW.plusSeconds(10)),
                line.signedAmounts(), List.of(line));
    }

    private static UUID id() {
        return new UUID(0x0195f8ab12347000L, UUID.randomUUID().getLeastSignificantBits());
    }
}
