package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.TaxClassification;
import com.netakiryosuke.productmaster.domain.entity.TaxRate;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import com.netakiryosuke.productmaster.domain.valueobject.SalesForm;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;

@EnabledIfEnvironmentVariable(named = "PRODUCT_MASTER_JDBC_TEST_URL", matches = "jdbc:postgresql:.*")
class JdbcTaxRateRepositoryIntegrationTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00.123456Z");
    private static final LocalDate FIRST_DAY = LocalDate.of(2027, 1, 1);
    private static final LocalDate CHANGE_DAY = LocalDate.of(2027, 4, 1);
    private static final LocalDate LATER_DAY = LocalDate.of(2027, 7, 1);

    @Test
    @DisplayName("税分類・販売形態の全期間を復元し、重複候補やOPENを変更せず他対象を除外する")
    void readsScopedPeriodsFromPostgresql() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                UUID taxClassificationId = registerClassification(fixture);
                UUID anotherClassificationId = registerClassification(fixture);
                TaxRate first = taxRate(taxClassificationId, SalesForm.DELIVERY, 800, FIRST_DAY, CHANGE_DAY, 2);
                TaxRate overlapping = taxRate(taxClassificationId, SalesForm.DELIVERY, 100,
                        FIRST_DAY.plusDays(1), CHANGE_DAY.minusDays(1), 1);
                TaxRate open = taxRate(taxClassificationId, SalesForm.DELIVERY, 0, LATER_DAY, null, 0);
                TaxRate otherSalesForm = taxRate(taxClassificationId, SalesForm.TAKEOUT, 10000, FIRST_DAY, null, 0);
                TaxRate otherClassification = taxRate(anotherClassificationId, SalesForm.DELIVERY,
                        100, FIRST_DAY, null, 0);
                insert(fixture, open);
                insert(fixture, overlapping);
                insert(fixture, first);
                insert(fixture, otherSalesForm);
                insert(fixture, otherClassification);

                Assertions.assertThat(fixture.taxRateRepository.findById(first.id())).contains(first);
                Assertions.assertThat(fixture.taxRateRepository.findById(open.id())).contains(open);
                Assertions.assertThat(fixture.taxRateRepository.findById(UUID.randomUUID())).isEmpty();
                Assertions.assertThat(fixture.taxRateRepository.findByTaxClassificationIdAndSalesForm(
                        taxClassificationId, SalesForm.DELIVERY)).containsExactly(first, overlapping, open);
                Assertions.assertThat(fixture.taxRateRepository.findByTaxClassificationIdAndSalesForm(
                        taxClassificationId, SalesForm.TAKEOUT)).containsExactly(otherSalesForm);
                Assertions.assertThat(fixture.taxRateRepository.findByTaxClassificationIdAndSalesForm(
                        anotherClassificationId, SalesForm.DELIVERY)).containsExactly(otherClassification);
                Assertions.assertThat(fixture.taxRateRepository.findByTaxClassificationIdAndSalesForm(
                        anotherClassificationId, SalesForm.TAKEOUT)).isEmpty();
                Assertions.assertThat(fixture.taxRateRepository.findByTaxClassificationIdAndSalesForm(
                        UUID.randomUUID(), SalesForm.DELIVERY)).isEmpty();
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    private UUID registerClassification(ProductPersistenceFixture fixture) {
        UUID id = UUID.randomUUID();
        fixture.taxClassificationRepository.save(new TaxClassification(id, "T-" + id, "試験税分類",
                MasterStatus.ACTIVE, 0, NOW));
        return id;
    }

    private TaxRate taxRate(UUID taxClassificationId, SalesForm salesForm, int rateBps,
            LocalDate effectiveFrom, LocalDate effectiveTo, long version) {
        return new TaxRate(UUID.randomUUID(), taxClassificationId, salesForm, rateBps,
                effectiveFrom, effectiveTo, version, NOW);
    }

    private void insert(ProductPersistenceFixture fixture, TaxRate taxRate) {
        fixture.jdbcTemplate.update("""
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
                    :id,
                    :taxClassificationId,
                    :salesForm,
                    :rateBps,
                    :effectiveFrom,
                    :effectiveTo,
                    :version,
                    :updatedAt
                )
                """, new MapSqlParameterSource()
                .addValue("id", taxRate.id())
                .addValue("taxClassificationId", taxRate.taxClassificationId())
                .addValue("salesForm", taxRate.salesForm().name())
                .addValue("rateBps", taxRate.rateBps())
                .addValue("effectiveFrom", taxRate.effectiveFrom())
                .addValue("effectiveTo", taxRate.effectiveTo())
                .addValue("version", taxRate.version())
                .addValue("updatedAt", taxRate.updatedAt().atOffset(ZoneOffset.UTC)));
    }
}
