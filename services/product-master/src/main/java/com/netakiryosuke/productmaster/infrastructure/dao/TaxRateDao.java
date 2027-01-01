package com.netakiryosuke.productmaster.infrastructure.dao;

import com.netakiryosuke.productmaster.domain.entity.TaxRate;
import com.netakiryosuke.productmaster.domain.valueobject.SalesForm;
import jakarta.validation.ConstraintViolationException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class TaxRateDao {
    private final JdbcClient jdbcClient;

    private final DataSource dataSource;

    public TaxRateDao(JdbcClient jdbcClient, DataSource dataSource) {
        this.jdbcClient = jdbcClient;
        this.dataSource = dataSource;
    }

    public Optional<TaxRate> selectById(UUID taxRateId) {
        return jdbcClient.sql("""
                SELECT
                    id,
                    tax_classification_id,
                    sales_form,
                    rate_bps,
                    effective_from,
                    effective_to,
                    version,
                    updated_at
                FROM product_master.tax_rates
                WHERE id = :taxRateId
                """)
                .param("taxRateId", taxRateId)
                .query(this::mapRate)
                .optional();
    }

    public List<TaxRate> selectByTaxClassificationIdAndSalesForm(UUID taxClassificationId, SalesForm salesForm) {
        return jdbcClient.sql("""
                SELECT
                    id,
                    tax_classification_id,
                    sales_form,
                    rate_bps,
                    effective_from,
                    effective_to,
                    version,
                    updated_at
                FROM product_master.tax_rates
                WHERE tax_classification_id = :taxClassificationId
                    AND sales_form = :salesForm
                ORDER BY effective_from, id
                """)
                .param("taxClassificationId", taxClassificationId)
                .param("salesForm", salesForm.name())
                .query(this::mapRate)
                .list();
    }

    public List<TaxRateSearchRow> selectPage(UUID taxClassificationId, SalesForm salesForm,
            LocalDate effectiveOn, int limit, long offset) {
        return jdbcClient.sql("""
                WITH matching AS (
                    SELECT
                        id,
                        tax_classification_id,
                        sales_form,
                        rate_bps,
                        effective_from,
                        effective_to,
                        version,
                        updated_at
                    FROM product_master.tax_rates
                    WHERE (CAST(:taxClassificationId AS uuid) IS NULL
                        OR tax_classification_id = CAST(:taxClassificationId AS uuid))
                        AND (CAST(:salesForm AS varchar) IS NULL
                            OR sales_form = CAST(:salesForm AS varchar))
                        AND (CAST(:effectiveOn AS date) IS NULL
                            OR (effective_from <= CAST(:effectiveOn AS date)
                                AND (effective_to IS NULL OR effective_to > CAST(:effectiveOn AS date))))
                ), totals AS (
                    SELECT COUNT(*) AS total_elements
                    FROM matching
                ), page_rows AS (
                    SELECT
                        id,
                        tax_classification_id,
                        sales_form,
                        rate_bps,
                        effective_from,
                        effective_to,
                        version,
                        updated_at
                    FROM matching
                    ORDER BY effective_from, id
                    LIMIT :limit OFFSET :offset
                )
                SELECT
                    totals.total_elements,
                    page_rows.id,
                    page_rows.tax_classification_id,
                    page_rows.sales_form,
                    page_rows.rate_bps,
                    page_rows.effective_from,
                    page_rows.effective_to,
                    page_rows.version,
                    page_rows.updated_at
                FROM totals
                LEFT JOIN page_rows ON TRUE
                ORDER BY page_rows.effective_from, page_rows.id
                """)
                .param("taxClassificationId", taxClassificationId)
                .param("salesForm", salesForm == null ? null : salesForm.name())
                .param("effectiveOn", effectiveOn)
                .param("limit", limit)
                .param("offset", offset)
                .query((resultSet, rowNumber) -> new TaxRateSearchRow(
                        resultSet.getLong("total_elements"),
                        resultSet.getObject("id", UUID.class),
                        resultSet.getObject("tax_classification_id", UUID.class),
                        resultSet.getString("sales_form"),
                        resultSet.getObject("rate_bps", Integer.class),
                        resultSet.getObject("effective_from", LocalDate.class),
                        resultSet.getObject("effective_to", LocalDate.class),
                        resultSet.getObject("version", Long.class),
                        resultSet.getObject("updated_at", OffsetDateTime.class)))
                .list();
    }

    public void insert(TaxRate taxRate) {
        requireWriteTransaction();
        int insertedRows = jdbcClient.sql("""
                INSERT INTO product_master.tax_rates (
                    id,
                    tax_classification_id,
                    sales_form,
                    rate_bps,
                    effective_from,
                    effective_to,
                    version,
                    updated_at
                ) VALUES (
                    :taxRateId,
                    :taxClassificationId,
                    :salesForm,
                    :rateBps,
                    :effectiveFrom,
                    :effectiveTo,
                    :version,
                    :updatedAt
                )
                """)
                .param("taxRateId", taxRate.id())
                .param("taxClassificationId", taxRate.taxClassificationId())
                .param("salesForm", taxRate.salesForm().name())
                .param("rateBps", taxRate.rateBps())
                .param("effectiveFrom", taxRate.effectiveFrom())
                .param("effectiveTo", taxRate.effectiveTo())
                .param("version", taxRate.version())
                .param("updatedAt", taxRate.updatedAt().atOffset(ZoneOffset.UTC))
                .update();
        if (insertedRows != 1) {
            throw new IllegalStateException("Unexpected inserted tax rate row count");
        }
    }

    public void update(TaxRate taxRate, long expectedVersion) {
        requireWriteTransaction();
        int updatedRows = jdbcClient.sql("""
                UPDATE product_master.tax_rates
                SET rate_bps = :rateBps,
                    effective_from = :effectiveFrom,
                    effective_to = :effectiveTo,
                    version = :version,
                    updated_at = :updatedAt
                WHERE id = :taxRateId
                    AND tax_classification_id = :taxClassificationId
                    AND sales_form = :salesForm
                    AND version = :expectedVersion
                """)
                .param("taxRateId", taxRate.id())
                .param("taxClassificationId", taxRate.taxClassificationId())
                .param("salesForm", taxRate.salesForm().name())
                .param("rateBps", taxRate.rateBps())
                .param("effectiveFrom", taxRate.effectiveFrom())
                .param("effectiveTo", taxRate.effectiveTo())
                .param("version", taxRate.version())
                .param("updatedAt", taxRate.updatedAt().atOffset(ZoneOffset.UTC))
                .param("expectedVersion", expectedVersion)
                .update();
        if (updatedRows != 1) {
            throw new IllegalStateException("Tax rate identity or version conflict");
        }
    }

    private void requireWriteTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !TransactionSynchronizationManager.hasResource(dataSource)) {
            throw new IllegalStateException("Tax rate writes require an enclosing write transaction");
        }
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            if (connection.getAutoCommit()) {
                throw new IllegalStateException("Tax rate writes require an enclosing write transaction");
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Tax rate transaction could not be verified", exception);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    private TaxRate mapRate(ResultSet resultSet, int rowNumber) throws SQLException {
        try {
            SalesForm salesForm = switch (resultSet.getString("sales_form")) {
                case "DELIVERY" -> SalesForm.DELIVERY;
                case "TAKEOUT" -> SalesForm.TAKEOUT;
                case "DINE_IN" -> SalesForm.DINE_IN;
                case null, default -> throw new IllegalArgumentException("Invalid stored sales form");
            };
            return new TaxRate(
                    resultSet.getObject("id", UUID.class),
                    resultSet.getObject("tax_classification_id", UUID.class),
                    salesForm,
                    resultSet.getObject("rate_bps", Integer.class),
                    resultSet.getObject("effective_from", LocalDate.class),
                    resultSet.getObject("effective_to", LocalDate.class),
                    resultSet.getObject("version", Long.class),
                    resultSet.getObject("updated_at", OffsetDateTime.class).toInstant());
        } catch (IllegalArgumentException | ConstraintViolationException | NullPointerException exception) {
            throw new IllegalStateException("Stored tax rate is invalid", exception);
        }
    }
}
