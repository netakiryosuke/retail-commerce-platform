package com.netakiryosuke.core.infrastructure.dao;

import com.netakiryosuke.core.domain.entity.ReturnDocument;
import com.netakiryosuke.core.domain.entity.ReturnLine;
import com.netakiryosuke.core.infrastructure.dto.ReturnDocumentRow;
import com.netakiryosuke.core.infrastructure.dto.ReturnLineRow;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ReturnDocumentDao {
    private final JdbcClient jdbcClient;

    public ReturnDocumentDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<UUID> selectIdByOrderIdAndSourceReturnId(UUID orderId, UUID sourceReturnId) {
        return jdbcClient.sql("""
                SELECT return_documents.id
                FROM core.return_documents
                INNER JOIN core.sale_documents ON sale_documents.id = return_documents.sale_document_id
                WHERE sale_documents.order_id = :orderId
                    AND return_documents.source_return_id = :sourceReturnId
                """)
                .param("orderId", orderId)
                .param("sourceReturnId", sourceReturnId)
                .query(UUID.class)
                .optional();
    }

    public Optional<ReturnDocumentRow> selectById(UUID id) {
        return select(id, false).stream().findFirst();
    }

    public List<ReturnDocumentRow> selectBySaleDocumentId(UUID saleDocumentId) {
        return select(saleDocumentId, true);
    }

    private List<ReturnDocumentRow> select(UUID id, boolean history) {
        return jdbcClient.sql("""
                SELECT
                    return_documents.id AS document_id,
                    return_documents.sale_document_id,
                    sale_documents.order_id,
                    sale_documents.source_shipment_id,
                    return_documents.source_return_id,
                    return_documents.event_id,
                    inbound_events.order_id AS inbound_order_id,
                    inbound_events.event_type,
                    return_documents.business_date,
                    return_documents.occurred_at,
                    return_documents.posted_at,
                    return_documents.gross_amount AS document_gross,
                    return_documents.discount_amount AS document_discount,
                    return_documents.net_amount AS document_net,
                    return_documents.tax_amount AS document_tax,
                    return_documents.card_amount,
                    return_lines.id AS line_id,
                    return_lines.sale_line_id,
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
                INNER JOIN core.inbound_events ON inbound_events.event_id = return_documents.event_id
                LEFT JOIN core.return_lines ON return_lines.return_document_id = return_documents.id
                LEFT JOIN core.sale_lines
                    ON sale_lines.id = return_lines.sale_line_id
                    AND sale_lines.sale_document_id = return_documents.sale_document_id
                WHERE (:history AND return_documents.sale_document_id = :id)
                    OR (NOT :history AND return_documents.id = :id)
                ORDER BY inbound_events.order_sequence, return_lines.id
                """)
                .param("id", id)
                .param("history", history)
                .query((ResultSetExtractor<List<ReturnDocumentRow>>) rows -> readDocuments(rows));
    }

    private List<ReturnDocumentRow> readDocuments(ResultSet rows) throws SQLException {
        List<ReturnDocumentRow> documents = new ArrayList<>();
        boolean hasRow = rows.next();
        while (hasRow) {
            UUID documentId = rows.getObject("document_id", UUID.class);
            UUID saleDocumentId = rows.getObject("sale_document_id", UUID.class);
            UUID orderId = rows.getObject("order_id", UUID.class);
            UUID shipmentId = rows.getObject("source_shipment_id", UUID.class);
            UUID returnId = rows.getObject("source_return_id", UUID.class);
            UUID eventId = rows.getObject("event_id", UUID.class);
            LocalDate businessDate = rows.getObject("business_date", LocalDate.class);
            OffsetDateTime occurredAt = rows.getObject("occurred_at", OffsetDateTime.class);
            OffsetDateTime postedAt = rows.getObject("posted_at", OffsetDateTime.class);
            long grossAmount = rows.getLong("document_gross");
            long discountAmount = rows.getLong("document_discount");
            long netAmount = rows.getLong("document_net");
            long taxAmount = rows.getLong("document_tax");
            long cardAmount = rows.getLong("card_amount");
            if (!Objects.equals(orderId, rows.getObject("inbound_order_id", UUID.class))
                    || !Objects.equals(rows.getString("event_type"), "ReturnRefunded")) {
                throw new IllegalStateException("Unmatched return inbound event");
            }
            List<ReturnLineRow> lines = new ArrayList<>();
            do {
                UUID lineId = rows.getObject("line_id", UUID.class);
                if (lineId != null) {
                    lines.add(readLine(rows, lineId));
                }
                hasRow = rows.next();
            } while (hasRow && documentId.equals(rows.getObject("document_id", UUID.class)));
            documents.add(new ReturnDocumentRow(documentId, saleDocumentId, orderId, shipmentId, returnId,
                    eventId, businessDate, occurredAt, postedAt, grossAmount, discountAmount, netAmount,
                    taxAmount, cardAmount, List.copyOf(lines)));
        }
        return List.copyOf(documents);
    }

    private ReturnLineRow readLine(ResultSet rows, UUID lineId) throws SQLException {
        UUID sourceLineId = rows.getObject("source_line_id", UUID.class);
        if (sourceLineId == null) {
            throw new IllegalStateException("Unmatched return original line");
        }
        return new ReturnLineRow(lineId, rows.getObject("sale_line_id", UUID.class),
                sourceLineId, rows.getString("line_type"),
                rows.getLong("signed_quantity"), rows.getLong("resellable_quantity"),
                rows.getLong("signed_gross_amount"), rows.getLong("signed_discount_amount"),
                rows.getLong("signed_net_amount"), rows.getLong("signed_tax_amount"),
                rows.getLong("signed_charge_amount"), rows.getLong("signed_cost_amount"),
                rows.getLong("used_points_returned"), rows.getLong("earned_points_revoked"),
                rows.getInt("tax_rate_basis_points"), rows.getLong("return_loss"));
    }

    public void lockOriginalSaleLines(UUID saleDocumentId) {
        String isolation = jdbcClient.sql("SELECT current_setting('transaction_isolation')")
                .query(String.class).single();
        if (!Objects.equals(isolation, "read committed")) {
            throw new IllegalStateException("Return persistence requires read committed");
        }
        List<UUID> lockedLines = jdbcClient.sql("""
                SELECT id
                FROM core.sale_lines
                WHERE sale_document_id = :saleDocumentId
                ORDER BY id
                FOR UPDATE
                """)
                .param("saleDocumentId", saleDocumentId)
                .query(UUID.class).list();
        if (lockedLines.isEmpty()) {
            throw new IllegalStateException("Original sale lines missing");
        }
    }

    public void insertDocument(ReturnDocument document) {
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
                SELECT
                    :id,
                    :saleDocumentId,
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
                FROM core.sale_documents
                INNER JOIN core.inbound_events ON inbound_events.order_id = sale_documents.order_id
                WHERE sale_documents.id = :saleDocumentId AND sale_documents.order_id = :orderId
                    AND sale_documents.source_shipment_id = :shipmentId
                    AND inbound_events.event_id = :eventId AND inbound_events.event_type = 'ReturnRefunded'
                    AND NOT EXISTS (
                        SELECT 1
                        FROM core.return_documents
                        INNER JOIN core.inbound_events AS previous_event
                            ON previous_event.event_id = return_documents.event_id
                        WHERE return_documents.sale_document_id = sale_documents.id
                            AND previous_event.order_sequence >= inbound_events.order_sequence
                    )
                """)
                .param("id", document.id())
                .param("saleDocumentId", document.saleDocumentId())
                .param("orderId", document.orderId())
                .param("shipmentId", document.originalShipmentId())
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
    }

    public void insertLine(UUID documentId, ReturnLine line) {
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
                SELECT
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
                    :usedPointsReturned,
                    :earnedPointsRevoked,
                    :loss
                FROM core.return_documents
                INNER JOIN core.sale_lines ON sale_lines.sale_document_id = return_documents.sale_document_id
                WHERE return_documents.id = :documentId AND sale_lines.id = :saleLineId
                    AND sale_lines.source_line_id = :sourceLineId AND sale_lines.line_type = :lineType
                    AND sale_lines.tax_rate_basis_points = :taxRate
                """)
                .param("id", line.id())
                .param("documentId", documentId)
                .param("saleLineId", line.saleLineId())
                .param("sourceLineId", line.originalLineId())
                .param("lineType", line.lineType().name())
                .param("taxRate", line.taxRateBasisPoints())
                .param("quantity", line.signedQuantity())
                .param("resellableQuantity", line.resellableQuantity())
                .param("gross", line.signedAmounts().grossAmount())
                .param("discount", line.signedAmounts().discountAmount())
                .param("charge", line.signedAmounts().chargeAmount())
                .param("net", line.signedAmounts().netAmount())
                .param("tax", line.signedAmounts().taxAmount())
                .param("cost", line.signedCostAmount())
                .param("usedPointsReturned", line.usedPointsReturned())
                .param("earnedPointsRevoked", line.earnedPointsRevoked())
                .param("loss", line.returnLoss())
                .update();
        requireOneRow(rows);
    }

    private static OffsetDateTime timestamp(Instant value) {
        if (value.getNano() % 1000 != 0) {
            throw new IllegalArgumentException("Sales timestamp exceeds PostgreSQL precision");
        }
        return value.atOffset(ZoneOffset.UTC);
    }

    private static void requireOneRow(int rows) {
        if (rows != 1) {
            throw new IllegalStateException("Unexpected return persistence row count");
        }
    }
}
