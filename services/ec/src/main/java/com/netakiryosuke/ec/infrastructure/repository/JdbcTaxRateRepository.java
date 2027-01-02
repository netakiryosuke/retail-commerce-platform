package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.TaxRate;
import com.netakiryosuke.ec.domain.repository.TaxRateRepository;
import com.netakiryosuke.ec.domain.valueobject.SalesForm;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcTaxRateRepository implements TaxRateRepository {
    private final JdbcClient jdbcClient;

    public JdbcTaxRateRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public List<TaxRate> findByTaxClassificationId(UUID taxClassificationId) {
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
                        ORDER BY sales_form, effective_from, id
                        """)
                .param("taxClassificationId", taxClassificationId)
                .query((resultSet, rowNumber) -> new TaxRate(
                        resultSet.getObject("id", UUID.class),
                        resultSet.getObject("tax_classification_id", UUID.class),
                        SalesForm.valueOf(resultSet.getString("sales_form")),
                        resultSet.getInt("rate_bps"),
                        resultSet.getObject("effective_from", LocalDate.class),
                        resultSet.getObject("effective_to", LocalDate.class),
                        resultSet.getLong("version"),
                        resultSet.getObject("updated_at", OffsetDateTime.class).toInstant()))
                .list();
    }
}
