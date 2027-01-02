package com.netakiryosuke.core.infrastructure.dao;

import com.netakiryosuke.core.infrastructure.dto.PeriodSalesSummaryRow;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class SalesSummaryDao {
    private final JdbcClient jdbcClient;

    public SalesSummaryDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public List<PeriodSalesSummaryRow> selectByDay(LocalDate businessDateFrom, LocalDate businessDateTo) {
        return selectByPeriod("day", businessDateFrom, businessDateTo);
    }

    public List<PeriodSalesSummaryRow> selectByMonth(LocalDate businessDateFrom, LocalDate businessDateTo) {
        return selectByPeriod("month", businessDateFrom, businessDateTo);
    }

    private List<PeriodSalesSummaryRow> selectByPeriod(String period, LocalDate businessDateFrom, LocalDate businessDateTo) {
        return jdbcClient.sql("""
                WITH posting_lines AS (
                    SELECT
                        sale_documents.business_date,
                        sale_lines.line_type,
                        'SALE' AS document_kind,
                        sale_lines.quantity,
                        sale_lines.net_amount,
                        sale_lines.tax_amount,
                        sale_lines.charge_amount,
                        sale_lines.discount_amount
                    FROM core.sale_documents
                    INNER JOIN core.sale_lines
                        ON sale_lines.sale_document_id = sale_documents.id
                    WHERE sale_documents.business_date BETWEEN :businessDateFrom AND :businessDateTo
                    UNION ALL
                    SELECT
                        return_documents.business_date,
                        sale_lines.line_type,
                        'RETURN' AS document_kind,
                        return_lines.signed_quantity,
                        return_lines.signed_net_amount,
                        return_lines.signed_tax_amount,
                        return_lines.signed_charge_amount,
                        return_lines.signed_discount_amount
                    FROM core.return_documents
                    INNER JOIN core.return_lines
                        ON return_lines.return_document_id = return_documents.id
                    INNER JOIN core.sale_lines
                        ON sale_lines.id = return_lines.sale_line_id
                    WHERE return_documents.business_date BETWEEN :businessDateFrom AND :businessDateTo
                )
                SELECT
                    CAST(date_trunc(:period, CAST(business_date AS timestamp)) AS date) AS period_start,
                    SUM(CASE WHEN line_type = 'PRODUCT' AND document_kind = 'SALE'
                        THEN net_amount ELSE 0 END) AS sale_net_amount,
                    SUM(CASE WHEN line_type = 'PRODUCT' AND document_kind = 'RETURN'
                        THEN net_amount ELSE 0 END) AS return_net_amount,
                    SUM(CASE WHEN line_type = 'SHIPPING' THEN net_amount ELSE 0 END) AS shipping_net_amount,
                    SUM(tax_amount) AS tax_amount,
                    SUM(charge_amount) AS card_amount,
                    SUM(discount_amount) AS point_discount_amount,
                    SUM(CASE WHEN line_type = 'PRODUCT' AND document_kind = 'SALE'
                        THEN quantity ELSE 0 END) AS sold_quantity,
                    SUM(CASE WHEN line_type = 'PRODUCT' AND document_kind = 'RETURN'
                        THEN quantity ELSE 0 END) AS returned_quantity
                FROM posting_lines
                GROUP BY period_start
                ORDER BY period_start
                """)
                .param("period", period)
                .param("businessDateFrom", businessDateFrom)
                .param("businessDateTo", businessDateTo)
                .query(PeriodSalesSummaryRow.class)
                .list();
    }
}
