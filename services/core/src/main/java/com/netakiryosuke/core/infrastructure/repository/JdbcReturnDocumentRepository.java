package com.netakiryosuke.core.infrastructure.repository;

import com.netakiryosuke.core.domain.entity.ReturnDocument;
import com.netakiryosuke.core.domain.entity.ReturnLine;
import com.netakiryosuke.core.domain.entity.SaleDocument;
import com.netakiryosuke.core.domain.repository.ReturnDocumentRepository;
import com.netakiryosuke.core.domain.repository.SaleDocumentRepository;
import com.netakiryosuke.core.domain.shared.SalesIdentifier;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.PostingTime;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcReturnDocumentRepository implements ReturnDocumentRepository {
    private final JdbcClient jdbcClient;
    private final SaleDocumentRepository saleRepository;

    public JdbcReturnDocumentRepository(JdbcClient jdbcClient, SaleDocumentRepository saleRepository) {
        this.jdbcClient = jdbcClient;
        this.saleRepository = saleRepository;
    }

    @Override
    public Optional<ReturnDocument> findById(UUID id) {
        Optional<ReturnDocument> loaded = load(id);
        loaded.ifPresent(document -> {
            SaleDocument original = saleRepository.findById(document.saleDocumentId()).orElseThrow();
            long sequence = sequence(document, original);
            requireStoredReturnScope(original);
            document.validateAgainst(original, priorReturns(document, original, sequence));
        });
        return loaded;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ReturnDocument save(ReturnDocument document) {
        SalesIdentifier.requireNewId(document.id());
        document.lines().forEach(line -> SalesIdentifier.requireNewId(line.id()));
        // 元売上行をロックした後に履歴を再取得し、並行返品の先行確定分を必ず累積に含める。
        SaleDocument original = lockOriginal(document.saleDocumentId());
        long sequence = sequence(document, original);
        requireStoredReturnScope(original);
        if (hasLaterReturn(original, sequence)) {
            throw new IllegalStateException("Return event precedes a posted return");
        }
        document.validateAgainst(original, priorReturns(document, original, sequence));
        int rows = jdbcClient.sql("""
                INSERT INTO core.return_documents
                    (
                        id,
                        sale_document_id,
                        source_return_id,
                        event_id,
                        business_date,
                        occurred_at,
                        posted_at,
                        gross_amount,
                        discount_amount,
                        net_amount,
                        tax_amount,
                        card_amount
                    )
                VALUES (
                    :id,
                    :saleId,
                    :returnId,
                    :eventId,
                    :businessDate,
                    :occurredAt,
                    :postedAt,
                    :gross,
                    :discount,
                    :net,
                    :tax,
                    :charge
                )
                """)
                .param("id", document.id())
                .param("saleId", document.saleDocumentId())
                .param("returnId", document.sourceReturnId())
                .param("eventId", document.eventId())
                .param("businessDate", document.postingTime().businessDate())
                .param("occurredAt", timestamp(document.postingTime().occurredAt()))
                .param("postedAt", timestamp(document.postingTime().postedAt()))
                .param("gross", document.signedAmounts().grossAmount())
                .param("discount", document.signedAmounts().discountAmount())
                .param("net", document.signedAmounts().netAmount())
                .param("tax", document.signedAmounts().taxAmount())
                .param("charge", document.signedAmounts().chargeAmount())
                .update();
        requireOneRow(rows);
        for (ReturnLine line : document.lines()) {
            insertLine(document.id(), line);
        }
        return findById(document.id()).orElseThrow();
    }

    private SaleDocument lockOriginal(UUID saleId) {
        jdbcClient.sql("""
                SELECT id
                FROM core.sale_documents
                WHERE id = :saleId
                FOR UPDATE
                """)
                .param("saleId", saleId)
                .query(UUID.class)
                .optional()
                .orElseThrow();
        return saleRepository.findById(saleId).orElseThrow();
    }

    private long sequence(ReturnDocument document, SaleDocument original) {
        if (!document.orderId().equals(original.orderId())
                || !document.originalShipmentId().equals(original.sourceShipmentId())) {
            throw new IllegalArgumentException("Unmatched original sale");
        }
        return jdbcClient.sql("""
                SELECT return_event.order_sequence
                FROM core.inbound_events AS return_event
                INNER JOIN core.inbound_events AS shipment_event ON shipment_event.order_id = return_event.order_id
                WHERE return_event.event_id = :eventId AND return_event.order_id = :orderId
                    AND return_event.event_type = 'ReturnRefunded'
                    AND shipment_event.event_id = :shipmentEventId AND shipment_event.event_type = 'OrderShipped'
                    AND return_event.order_sequence > shipment_event.order_sequence
                """)
                .param("eventId", document.eventId())
                .param("orderId", original.orderId())
                .param("shipmentEventId", original.eventId())
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new IllegalStateException("Unmatched return inbound event"));
    }

    private void requireStoredReturnScope(SaleDocument original) {
        boolean corrupt = jdbcClient.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM core.return_documents
                    WHERE return_documents.sale_document_id = :saleId
                        AND NOT EXISTS (
                            SELECT 1 FROM core.inbound_events AS return_event
                            INNER JOIN core.inbound_events AS shipment_event
                                ON shipment_event.order_id = return_event.order_id
                            WHERE return_event.event_id = return_documents.event_id
                                AND return_event.order_id = :orderId AND return_event.event_type = 'ReturnRefunded'
                                AND shipment_event.event_id = :shipmentEventId AND shipment_event.event_type = 'OrderShipped'
                                AND return_event.order_sequence > shipment_event.order_sequence
                        )
                )
                """)
                .param("saleId", original.id())
                .param("orderId", original.orderId())
                .param("shipmentEventId", original.eventId())
                .query(Boolean.class)
                .single();
        if (corrupt) {
            throw new IllegalStateException("Stored return event does not match original sale");
        }
    }

    private boolean hasLaterReturn(SaleDocument original, long sequence) {
        return jdbcClient.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM core.return_documents
                    INNER JOIN core.inbound_events ON inbound_events.event_id = return_documents.event_id
                    WHERE return_documents.sale_document_id = :saleId AND inbound_events.order_sequence >= :sequence
                )
                """)
                .param("saleId", original.id())
                .param("sequence", sequence)
                .query(Boolean.class)
                .single();
    }

    private List<ReturnDocument> priorReturns(ReturnDocument document, SaleDocument original, long sequence) {
        // 返品配賦の順序は発生時刻・IDではなく、永続化済みの金融イベント通番で決まる。
        List<Optional<UUID>> ids = jdbcClient.sql("""
                SELECT CASE WHEN inbound_events.order_sequence > shipment_event.order_sequence
                            THEN return_documents.id ELSE NULL END AS id
                FROM core.inbound_events
                INNER JOIN core.inbound_events AS shipment_event ON shipment_event.event_id = :shipmentEventId
                LEFT JOIN core.return_documents ON return_documents.event_id = inbound_events.event_id
                    AND return_documents.sale_document_id = :saleId
                WHERE inbound_events.order_id = :orderId AND inbound_events.event_type = 'ReturnRefunded'
                    AND inbound_events.order_sequence < :sequence
                ORDER BY inbound_events.order_sequence
                """)
                .param("saleId", original.id())
                .param("orderId", document.orderId())
                .param("sequence", sequence)
                .param("shipmentEventId", original.eventId())
                .query((rows, rowNumber) -> Optional.ofNullable(rows.getObject("id", UUID.class)))
                .list();
        List<ReturnDocument> previous = new ArrayList<>();
        for (Optional<UUID> id : ids) {
            UUID documentId = id.orElseThrow(() -> new IllegalStateException("Prior return event has no matching document"));
            previous.add(load(documentId).orElseThrow());
        }
        return previous;
    }

    private Optional<ReturnDocument> load(UUID id) {
        return jdbcClient.sql("""
                SELECT
                    return_documents.id AS document_id,
                    return_documents.sale_document_id,
                    sale_documents.order_id,
                    sale_documents.source_shipment_id,
                    return_documents.source_return_id,
                    return_documents.event_id,
                    return_documents.business_date,
                    return_documents.occurred_at,
                    return_documents.posted_at,
                    return_documents.gross_amount,
                    return_documents.discount_amount,
                    return_documents.net_amount,
                    return_documents.tax_amount,
                    return_documents.card_amount,
                    return_lines.id,
                    return_lines.sale_line_id,
                    sale_lines.sale_document_id AS original_sale_id,
                    sale_lines.source_line_id,
                    sale_lines.line_type,
                    sale_lines.tax_rate_basis_points,
                    return_lines.signed_quantity,
                    return_lines.resellable_quantity,
                    return_lines.signed_gross_amount,
                    return_lines.signed_discount_amount,
                    return_lines.signed_net_amount,
                    return_lines.signed_tax_amount,
                    return_lines.signed_charge_amount,
                    return_lines.signed_cost_amount,
                    return_lines.used_points_returned,
                    return_lines.earned_points_revoked,
                    return_lines.return_loss
                FROM core.return_documents
                INNER JOIN core.sale_documents ON sale_documents.id = return_documents.sale_document_id
                LEFT JOIN core.return_lines ON return_lines.return_document_id = return_documents.id
                LEFT JOIN core.sale_lines ON sale_lines.id = return_lines.sale_line_id
                WHERE return_documents.id = :id
                ORDER BY return_lines.id
                """)
                .param("id", id)
                .query((ResultSetExtractor<Optional<ReturnDocument>>)
                        JdbcReturnDocumentRepository::mapDocument);
    }

    private static Optional<ReturnDocument> mapDocument(ResultSet rows) throws SQLException {
        if (!rows.next()) {
            return Optional.empty();
        }
        UUID id = rows.getObject("document_id", UUID.class);
        UUID saleId = rows.getObject("sale_document_id", UUID.class);
        UUID orderId = rows.getObject("order_id", UUID.class);
        UUID shipmentId = rows.getObject("source_shipment_id", UUID.class);
        UUID returnId = rows.getObject("source_return_id", UUID.class);
        UUID eventId = rows.getObject("event_id", UUID.class);
        PostingTime time = new PostingTime(rows.getObject("business_date", LocalDate.class),
                rows.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                rows.getObject("posted_at", OffsetDateTime.class).toInstant());
        LedgerAmounts amounts = new LedgerAmounts(rows.getLong("gross_amount"), rows.getLong("discount_amount"),
                rows.getLong("net_amount"), rows.getLong("tax_amount"), rows.getLong("card_amount"));
        List<ReturnLine> lines = new ArrayList<>();
        do {
            if (rows.getObject("id", UUID.class) != null) {
                if (!saleId.equals(rows.getObject("original_sale_id", UUID.class))) {
                    throw new IllegalStateException("Return line belongs to a different sale");
                }
                lines.add(mapLine(rows));
            }
        } while (rows.next());
        return Optional.of(new ReturnDocument(id, saleId, orderId, shipmentId, returnId, eventId, time, amounts, lines));
    }

    private static ReturnLine mapLine(ResultSet rows) throws SQLException {
        LedgerAmounts amounts = new LedgerAmounts(rows.getLong("signed_gross_amount"),
                rows.getLong("signed_discount_amount"), rows.getLong("signed_net_amount"),
                rows.getLong("signed_tax_amount"), rows.getLong("signed_charge_amount"));
        return new ReturnLine(rows.getObject("id", UUID.class), rows.getObject("sale_line_id", UUID.class),
                rows.getObject("source_line_id", UUID.class), SaleLineType.valueOf(rows.getString("line_type")),
                rows.getLong("signed_quantity"), rows.getLong("resellable_quantity"), amounts,
                rows.getLong("signed_cost_amount"), rows.getLong("used_points_returned"),
                rows.getLong("earned_points_revoked"), rows.getInt("tax_rate_basis_points"), rows.getLong("return_loss"));
    }

    private void insertLine(UUID documentId, ReturnLine line) {
        int rows = jdbcClient.sql("""
                INSERT INTO core.return_lines
                    (
                        id,
                        return_document_id,
                        sale_line_id,
                        signed_quantity,
                        resellable_quantity,
                        signed_gross_amount,
                        signed_discount_amount,
                        signed_charge_amount,
                        signed_net_amount,
                        signed_tax_amount,
                        signed_cost_amount,
                        used_points_returned,
                        earned_points_revoked,
                        return_loss
                    )
                VALUES (
                    :id,
                    :documentId,
                    :saleLineId,
                    :quantity,
                    :resellableQuantity,
                    :gross,
                    :discount,
                    :charge,
                    :net,
                    :tax,
                    :cost,
                    :usedPoints,
                    :earnedPoints,
                    :loss
                )
                """)
                .param("id", line.id())
                .param("documentId", documentId)
                .param("saleLineId", line.saleLineId())
                .param("quantity", line.signedQuantity())
                .param("resellableQuantity", line.resellableQuantity())
                .param("gross", line.signedAmounts().grossAmount())
                .param("discount", line.signedAmounts().discountAmount())
                .param("charge", line.signedAmounts().chargeAmount())
                .param("net", line.signedAmounts().netAmount())
                .param("tax", line.signedAmounts().taxAmount())
                .param("cost", line.signedCostAmount())
                .param("usedPoints", line.usedPointsReturned())
                .param("earnedPoints", line.earnedPointsRevoked())
                .param("loss", line.returnLoss())
                .update();
        requireOneRow(rows);
    }

    private static OffsetDateTime timestamp(Instant value) {
        if (value.getNano() % 1000 != 0) {
            throw new IllegalArgumentException("Return timestamp exceeds PostgreSQL precision");
        }
        return value.atOffset(ZoneOffset.UTC);
    }

    private static void requireOneRow(int rows) {
        if (rows != 1) {
            throw new IllegalStateException("Unexpected return persistence row count");
        }
    }
}
