package com.netakiryosuke.core.infrastructure.dao;

import com.netakiryosuke.core.domain.entity.SaleDocument;
import com.netakiryosuke.core.domain.entity.SaleLine;
import com.netakiryosuke.core.domain.valueobject.CostSnapshot;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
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

@Repository
public class SaleDocumentDao {
    private final JdbcClient jdbcClient;

    public SaleDocumentDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public record SaleDocumentRow(
            UUID id, UUID orderId, UUID sourceShipmentId, UUID eventId,
            LocalDate businessDate, OffsetDateTime occurredAt, OffsetDateTime postedAt,
            long grossAmount, long discountAmount, long netAmount, long taxAmount, long cardAmount,
            List<SaleLineRow> lines) {
    }

    public record SaleLineRow(
            UUID id, UUID sourceLineId, String lineType, UUID skuId, UUID commonCategoryId,
            String categoryName, String skuName, long quantity, long grossAmount, long discountAmount,
            long netAmount, long taxAmount, long chargeAmount, long usedPoints, long earnedPoints,
            int taxRateBasisPoints, long unitCost, UUID costVersionId, Long costVersion) {
    }

    public Optional<SaleDocumentRow> selectById(UUID id) {
        return jdbcClient.sql("""
                SELECT
                    sale_documents.id AS document_id,
                    sale_documents.order_id,
                    sale_documents.source_shipment_id,
                    sale_documents.event_id,
                    sale_documents.business_date,
                    sale_documents.occurred_at,
                    sale_documents.posted_at,
                    sale_documents.gross_amount AS document_gross,
                    sale_documents.discount_amount AS document_discount,
                    sale_documents.net_amount AS document_net,
                    sale_documents.tax_amount AS document_tax,
                    sale_documents.card_amount,
                    sale_lines.id,
                    sale_lines.source_line_id,
                    sale_lines.line_type,
                    sale_lines.sku_id,
                    sale_lines.common_category_id,
                    sale_lines.category_name,
                    sale_lines.sku_name,
                    sale_lines.quantity,
                    sale_lines.gross_amount,
                    sale_lines.discount_amount,
                    sale_lines.net_amount,
                    sale_lines.tax_amount,
                    sale_lines.charge_amount,
                    sale_lines.used_points,
                    sale_lines.earned_points,
                    sale_lines.tax_rate_basis_points,
                    sale_lines.unit_cost,
                    sale_lines.cost_version_id,
                    sale_lines.cost_version
                FROM core.sale_documents
                LEFT JOIN core.sale_lines ON sale_lines.sale_document_id = sale_documents.id
                WHERE sale_documents.id = :id
                ORDER BY sale_lines.id
                """)
                .param("id", id)
                .query((ResultSetExtractor<Optional<SaleDocumentRow>>) rows -> {
                    if (!rows.next()) {
                        return Optional.empty();
                    }
                    UUID documentId = rows.getObject("document_id", UUID.class);
                    UUID orderId = rows.getObject("order_id", UUID.class);
                    UUID shipmentId = rows.getObject("source_shipment_id", UUID.class);
                    UUID eventId = rows.getObject("event_id", UUID.class);
                    LocalDate businessDate = rows.getObject("business_date", LocalDate.class);
                    OffsetDateTime occurredAt = rows.getObject("occurred_at", OffsetDateTime.class);
                    OffsetDateTime postedAt = rows.getObject("posted_at", OffsetDateTime.class);
                    long grossAmount = rows.getLong("document_gross");
                    long discountAmount = rows.getLong("document_discount");
                    long netAmount = rows.getLong("document_net");
                    long taxAmount = rows.getLong("document_tax");
                    long cardAmount = rows.getLong("card_amount");
                    List<SaleLineRow> lines = new ArrayList<>();
                    do {
                        UUID lineId = rows.getObject("id", UUID.class);
                        if (lineId != null) {
                            lines.add(new SaleLineRow(
                                    lineId,
                                    rows.getObject("source_line_id", UUID.class),
                                    rows.getString("line_type"),
                                    rows.getObject("sku_id", UUID.class),
                                    rows.getObject("common_category_id", UUID.class),
                                    rows.getString("category_name"),
                                    rows.getString("sku_name"),
                                    rows.getLong("quantity"),
                                    rows.getLong("gross_amount"),
                                    rows.getLong("discount_amount"),
                                    rows.getLong("net_amount"),
                                    rows.getLong("tax_amount"),
                                    rows.getLong("charge_amount"),
                                    rows.getLong("used_points"),
                                    rows.getLong("earned_points"),
                                    rows.getInt("tax_rate_basis_points"),
                                    rows.getLong("unit_cost"),
                                    rows.getObject("cost_version_id", UUID.class),
                                    rows.getObject("cost_version", Long.class)));
                        }
                    } while (rows.next());
                    return Optional.of(new SaleDocumentRow(documentId, orderId, shipmentId, eventId,
                            businessDate, occurredAt, postedAt, grossAmount, discountAmount, netAmount,
                            taxAmount, cardAmount, List.copyOf(lines)));
                });
    }

    public void insertDocument(SaleDocument document) {
        int rows = jdbcClient.sql("""
                INSERT INTO core.sale_documents
                    (
                        id,
                        order_id,
                        source_shipment_id,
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
                    :orderId,
                    :shipmentId,
                    :eventId,
                    :businessDate,
                    :occurredAt,
                    :postedAt,
                    :gross,
                    :discount,
                    :net,
                    :tax,
                    :charge
                FROM core.inbound_events
                WHERE event_id = :eventId AND order_id = :orderId AND event_type = 'OrderShipped'
                """)
                .param("id", document.id())
                .param("orderId", document.orderId())
                .param("shipmentId", document.sourceShipmentId())
                .param("eventId", document.eventId())
                .param("businessDate", document.postingTime().businessDate())
                .param("occurredAt", timestamp(document.postingTime().occurredAt()))
                .param("postedAt", timestamp(document.postingTime().postedAt()))
                .param("gross", document.amounts().grossAmount())
                .param("discount", document.amounts().discountAmount())
                .param("net", document.amounts().netAmount())
                .param("tax", document.amounts().taxAmount())
                .param("charge", document.amounts().chargeAmount())
                .update();
        requireOneRow(rows);
    }

    public void insertLine(UUID documentId, SaleLine line) {
        ProductSnapshot product = line.product();
        CostSnapshot cost = line.cost();
        int rows = jdbcClient.sql("""
                INSERT INTO core.sale_lines
                    (
                        id,
                        sale_document_id,
                        source_line_id,
                        line_type,
                        sku_id,
                        common_category_id,
                        category_name,
                        sku_name,
                        quantity,
                        gross_amount,
                        discount_amount,
                        net_amount,
                        tax_amount,
                        charge_amount,
                        used_points,
                        earned_points,
                        tax_rate_basis_points,
                        unit_cost,
                        cost_version_id,
                        cost_version
                    )
                VALUES (
                    :id,
                    :documentId,
                    :sourceId,
                    :lineType,
                    :skuId,
                    :categoryId,
                    :categoryName,
                    :skuName,
                    :quantity,
                    :gross,
                    :discount,
                    :net,
                    :tax,
                    :charge,
                    :usedPoints,
                    :earnedPoints,
                    :taxRate,
                    :unitCost,
                    :costId,
                    :costVersion
                )
                """)
                .param("id", line.id())
                .param("documentId", documentId)
                .param("sourceId", line.sourceLineId())
                .param("lineType", line.lineType().name())
                .param("skuId", product == null ? null : product.skuId())
                .param("categoryId", product == null ? null : product.commonCategoryId())
                .param("categoryName", product == null ? null : product.categoryName())
                .param("skuName", product == null ? null : product.skuName())
                .param("quantity", line.quantity())
                .param("gross", line.amounts().grossAmount())
                .param("discount", line.amounts().discountAmount())
                .param("net", line.amounts().netAmount())
                .param("tax", line.amounts().taxAmount())
                .param("charge", line.amounts().chargeAmount())
                .param("usedPoints", line.usedPoints())
                .param("earnedPoints", line.earnedPoints())
                .param("taxRate", line.taxRateBasisPoints())
                .param("unitCost", cost == null ? 0 : cost.unitCost())
                .param("costId", cost == null ? null : cost.costVersionId())
                .param("costVersion", cost == null ? null : cost.costVersion())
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
            throw new IllegalStateException("Unexpected sales persistence row count");
        }
    }
}
