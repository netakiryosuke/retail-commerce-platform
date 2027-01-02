package com.netakiryosuke.core.infrastructure.dao;

import com.netakiryosuke.core.infrastructure.dto.MonthlyMarginSummaryRow;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class MarginSummaryDao {
    private final JdbcClient jdbcClient;

    public MarginSummaryDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public List<MonthlyMarginSummaryRow> selectByMonth(LocalDate businessDateFrom, LocalDate businessDateTo) {
        return jdbcClient.sql("""
                WITH posting_lines AS (
                    SELECT
                        sale_documents.business_date,
                        sale_lines.net_amount,
                        CAST(sale_lines.unit_cost AS numeric) * sale_lines.quantity AS cost_amount,
                        0 AS return_loss
                    FROM core.sale_documents
                    INNER JOIN core.sale_lines
                        ON sale_lines.sale_document_id = sale_documents.id
                    WHERE sale_documents.business_date BETWEEN :businessDateFrom AND :businessDateTo
                        AND sale_lines.line_type = 'PRODUCT'
                    UNION ALL
                    SELECT
                        return_documents.business_date,
                        return_lines.signed_net_amount,
                        return_lines.signed_cost_amount,
                        return_lines.return_loss
                    FROM core.return_documents
                    INNER JOIN core.return_lines
                        ON return_lines.return_document_id = return_documents.id
                    INNER JOIN core.sale_lines
                        ON sale_lines.id = return_lines.sale_line_id
                    WHERE return_documents.business_date BETWEEN :businessDateFrom AND :businessDateTo
                        AND sale_lines.line_type = 'PRODUCT'
                )
                SELECT
                    CAST(date_trunc('month', CAST(business_date AS timestamp)) AS date) AS month_start,
                    SUM(net_amount) AS net_product_sales,
                    SUM(cost_amount) AS expected_cost_amount,
                    SUM(return_loss) AS return_loss
                FROM posting_lines
                GROUP BY month_start
                ORDER BY month_start
                """)
                .param("businessDateFrom", businessDateFrom)
                .param("businessDateTo", businessDateTo)
                .query(MonthlyMarginSummaryRow.class)
                .list();
    }
}
