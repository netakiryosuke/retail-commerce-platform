package com.netakiryosuke.core.infrastructure.repository;

import com.netakiryosuke.core.domain.entity.SaleDocument;
import com.netakiryosuke.core.domain.entity.SaleLine;
import com.netakiryosuke.core.domain.repository.SaleDocumentRepository;
import com.netakiryosuke.core.domain.shared.SalesIdentifier;
import com.netakiryosuke.core.domain.valueobject.CostSnapshot;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.PostingTime;
import com.netakiryosuke.core.domain.valueobject.ProductSnapshot;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import java.sql.Connection;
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
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
public class JdbcSaleDocumentRepository implements SaleDocumentRepository {
    private final JdbcClient jdbcClient;
    private final DataSource dataSource;
    private final TransactionTemplate participant;

    public JdbcSaleDocumentRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource);
        jdbcClient = JdbcClient.create(dataSource);
        DataSourceTransactionManager manager = new DataSourceTransactionManager(dataSource);
        manager.setValidateExistingTransaction(true);
        participant = new TransactionTemplate(manager);
        participant.setPropagationBehavior(TransactionDefinition.PROPAGATION_MANDATORY);
        participant.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public Optional<SaleDocument> findById(UUID id) {
        return jdbcClient.sql("""
                SELECT sale_documents.id AS document_id, sale_documents.order_id,
                       sale_documents.source_shipment_id, sale_documents.event_id, sale_documents.business_date,
                       sale_documents.occurred_at, sale_documents.posted_at, sale_documents.gross_amount AS document_gross,
                       sale_documents.discount_amount AS document_discount, sale_documents.net_amount AS document_net,
                       sale_documents.tax_amount AS document_tax, sale_documents.card_amount,
                       sale_lines.id, sale_lines.source_line_id, sale_lines.line_type, sale_lines.sku_id,
                       sale_lines.common_category_id, sale_lines.category_name, sale_lines.sku_name, sale_lines.quantity,
                       sale_lines.gross_amount, sale_lines.discount_amount, sale_lines.net_amount, sale_lines.tax_amount,
                       sale_lines.charge_amount, sale_lines.used_points, sale_lines.earned_points,
                       sale_lines.tax_rate_basis_points, sale_lines.unit_cost, sale_lines.cost_version_id, sale_lines.cost_version
                FROM core.sale_documents
                LEFT JOIN core.sale_lines ON sale_lines.sale_document_id = sale_documents.id
                WHERE sale_documents.id = :id
                ORDER BY sale_lines.id
                """).param("id", id).query((ResultSetExtractor<Optional<SaleDocument>>)
                        JdbcSaleDocumentRepository::mapDocument);
    }

    @Override
    public SaleDocument save(SaleDocument document) {
        return inWriteTransaction(() -> insert(document));
    }

    DataSource dataSource() {
        return dataSource;
    }

    <T> T inWriteTransaction(Supplier<T> operation) {
        return participant.execute(status -> {
            requireWriteTransaction();
            return operation.get();
        });
    }

    Optional<SaleDocument> lockById(UUID id) {
        Optional<UUID> locked = jdbcClient.sql("""
                SELECT id FROM core.sale_documents WHERE id = :id FOR UPDATE
                """).param("id", id).query(UUID.class).optional();
        return locked.isEmpty() ? Optional.empty() : findById(id);
    }

    private SaleDocument insert(SaleDocument document) {
        SalesIdentifier.requireNewId(document.id());
        document.lines().forEach(line -> SalesIdentifier.requireNewId(line.id()));
        int rows = jdbcClient.sql("""
                INSERT INTO core.sale_documents
                    (id, order_id, source_shipment_id, event_id, business_date, occurred_at, posted_at,
                     gross_amount, discount_amount, net_amount, tax_amount, card_amount)
                SELECT :id, :orderId, :shipmentId, :eventId, :businessDate, :occurredAt, :postedAt,
                       :gross, :discount, :net, :tax, :charge
                FROM core.inbound_events
                WHERE event_id = :eventId AND order_id = :orderId AND event_type = 'OrderShipped'
                """).param("id", document.id()).param("orderId", document.orderId())
                .param("shipmentId", document.sourceShipmentId()).param("eventId", document.eventId())
                .param("businessDate", document.postingTime().businessDate())
                .param("occurredAt", timestamp(document.postingTime().occurredAt()))
                .param("postedAt", timestamp(document.postingTime().postedAt()))
                .param("gross", document.amounts().grossAmount()).param("discount", document.amounts().discountAmount())
                .param("net", document.amounts().netAmount()).param("tax", document.amounts().taxAmount())
                .param("charge", document.amounts().chargeAmount()).update();
        requireOneRow(rows);
        for (SaleLine line : document.lines()) {
            insertLine(document.id(), line);
        }
        return findById(document.id()).orElseThrow();
    }

    private void requireWriteTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !Integer.valueOf(TransactionDefinition.ISOLATION_READ_COMMITTED)
                    .equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel())
                || !(TransactionSynchronizationManager.getResource(dataSource) instanceof ConnectionHolder holder)
                || !holder.isSynchronizedWithTransaction()) {
            throw new IllegalStateException("Sales writes require an enlisted READ COMMITTED transaction");
        }
        boolean valid = false;
        try {
            Connection connection = holder.getConnection();
            valid = !connection.getAutoCommit() && !connection.isReadOnly()
                    && connection.getTransactionIsolation() == Connection.TRANSACTION_READ_COMMITTED
                    && DataSourceUtils.isConnectionTransactional(connection, dataSource);
        } catch (SQLException ignored) {
            // JDBC例外の接続情報が外部へ伝播しないよう検証結果のみを使用する。
            valid = false;
        }
        if (!valid) {
            throw new IllegalStateException("Sales connection is not enlisted for writing");
        }
    }

    private void insertLine(UUID documentId, SaleLine line) {
        ProductSnapshot product = line.product();
        CostSnapshot cost = line.cost();
        int rows = jdbcClient.sql("""
                INSERT INTO core.sale_lines
                    (id, sale_document_id, source_line_id, line_type, sku_id, common_category_id, category_name,
                     sku_name, quantity, gross_amount, discount_amount, net_amount, tax_amount, charge_amount,
                     used_points, earned_points, tax_rate_basis_points, unit_cost, cost_version_id, cost_version)
                VALUES (:id, :documentId, :sourceId, :lineType, :skuId, :categoryId, :categoryName,
                        :skuName, :quantity, :gross, :discount, :net, :tax, :charge,
                        :usedPoints, :earnedPoints, :taxRate, :unitCost, :costId, :costVersion)
                """).param("id", line.id()).param("documentId", documentId).param("sourceId", line.sourceLineId())
                .param("lineType", line.lineType().name()).param("skuId", product == null ? null : product.skuId())
                .param("categoryId", product == null ? null : product.commonCategoryId())
                .param("categoryName", product == null ? null : product.categoryName())
                .param("skuName", product == null ? null : product.skuName())
                .param("quantity", line.quantity()).param("gross", line.amounts().grossAmount())
                .param("discount", line.amounts().discountAmount()).param("net", line.amounts().netAmount())
                .param("tax", line.amounts().taxAmount()).param("charge", line.amounts().chargeAmount())
                .param("usedPoints", line.usedPoints()).param("earnedPoints", line.earnedPoints())
                .param("taxRate", line.taxRateBasisPoints()).param("unitCost", cost == null ? 0 : cost.unitCost())
                .param("costId", cost == null ? null : cost.costVersionId())
                .param("costVersion", cost == null ? null : cost.costVersion()).update();
        requireOneRow(rows);
    }

    private static Optional<SaleDocument> mapDocument(ResultSet rows) throws SQLException {
        if (!rows.next()) {
            return Optional.empty();
        }
        UUID id = rows.getObject("document_id", UUID.class);
        UUID orderId = rows.getObject("order_id", UUID.class);
        UUID shipmentId = rows.getObject("source_shipment_id", UUID.class);
        UUID eventId = rows.getObject("event_id", UUID.class);
        PostingTime time = new PostingTime(rows.getObject("business_date", LocalDate.class),
                rows.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                rows.getObject("posted_at", OffsetDateTime.class).toInstant());
        LedgerAmounts amounts = new LedgerAmounts(rows.getLong("document_gross"), rows.getLong("document_discount"),
                rows.getLong("document_net"), rows.getLong("document_tax"), rows.getLong("card_amount"));
        List<SaleLine> lines = new ArrayList<>();
        do {
            if (rows.getObject("id", UUID.class) != null) {
                lines.add(mapLine(rows));
            }
        } while (rows.next());
        return Optional.of(new SaleDocument(id, orderId, shipmentId, eventId, time, amounts, lines));
    }

    private static SaleLine mapLine(ResultSet rows) throws SQLException {
        SaleLineType type = SaleLineType.valueOf(rows.getString("line_type"));
        ProductSnapshot product = type == SaleLineType.PRODUCT
                ? new ProductSnapshot(rows.getObject("sku_id", UUID.class), rows.getObject("common_category_id", UUID.class),
                        rows.getString("sku_name"), rows.getString("category_name")) : null;
        CostSnapshot cost = type == SaleLineType.PRODUCT
                ? new CostSnapshot(rows.getObject("cost_version_id", UUID.class), rows.getLong("cost_version"),
                        rows.getLong("unit_cost")) : null;
        LedgerAmounts amounts = new LedgerAmounts(rows.getLong("gross_amount"), rows.getLong("discount_amount"),
                rows.getLong("net_amount"), rows.getLong("tax_amount"), rows.getLong("charge_amount"));
        return new SaleLine(rows.getObject("id", UUID.class), rows.getObject("source_line_id", UUID.class),
                type, product, rows.getLong("quantity"), amounts, rows.getLong("used_points"),
                rows.getLong("earned_points"), rows.getInt("tax_rate_basis_points"), cost);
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
