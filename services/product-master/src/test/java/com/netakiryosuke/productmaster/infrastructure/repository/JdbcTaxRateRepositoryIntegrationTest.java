package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.TaxClassification;
import com.netakiryosuke.productmaster.domain.entity.TaxRate;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import com.netakiryosuke.productmaster.domain.valueobject.SalesForm;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.transaction.support.TransactionTemplate;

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

    @Test
    @DisplayName("親ロック下で旧OPENを閉じ未来版を追加・更新し、古い版を拒否して全変更をロールバックする")
    void savesAndUpdatesTaxRateVersions() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();
        UUID firstId = UUID.randomUUID();
        UUID successorId = UUID.randomUUID();

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                UUID classificationId = registerClassification(fixture);
                Assertions.assertThat(fixture.taxClassificationRepository.findByIdForUpdate(classificationId))
                        .isPresent();
                TaxRate first = new TaxRate(firstId, classificationId, SalesForm.DELIVERY,
                        800, FIRST_DAY, null, 0, NOW);
                Assertions.assertThat(fixture.taxRateRepository.save(first)).isEqualTo(first);
                TaxRate closed = first.closeForSuccessor(CHANGE_DAY, FIRST_DAY, NOW.plusSeconds(1));
                fixture.taxRateRepository.save(closed);
                TaxRate successor = new TaxRate(successorId, classificationId, SalesForm.DELIVERY,
                        100, CHANGE_DAY, null, 0, NOW.plusSeconds(1));
                fixture.taxRateRepository.save(successor);
                TaxRate updated = successor.updateFuture(200, CHANGE_DAY, null, FIRST_DAY, NOW.plusSeconds(2));
                fixture.taxRateRepository.save(updated);

                Assertions.assertThatThrownBy(() -> fixture.taxRateRepository.save(
                        successor.updateFuture(300, CHANGE_DAY, null, FIRST_DAY, NOW.plusSeconds(3))))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessage("Tax rate identity or version conflict");
                Assertions.assertThat(fixture.taxRateRepository.findById(firstId)).contains(closed);
                Assertions.assertThat(fixture.taxRateRepository.findById(successorId)).contains(updated);
            } finally {
                transaction.setRollbackOnly();
            }
        });
        Assertions.assertThat(fixture.taxRateRepository.findById(firstId)).isEmpty();
        Assertions.assertThat(fixture.taxRateRepository.findById(successorId)).isEmpty();
    }

    @Test
    @DisplayName("読取専用および別DataSourceのトランザクションでは書込を拒否する")
    void rejectsWrongTransaction() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();
        ProductPersistenceFixture anotherFixture = new ProductPersistenceFixture();
        TaxRate rate = taxRate(UUID.randomUUID(), SalesForm.DELIVERY, 800, FIRST_DAY, null, 0);
        TransactionTemplate readOnly = new TransactionTemplate(fixture.transactionTemplate.getTransactionManager());
        readOnly.setReadOnly(true);

        // When・Then
        readOnly.executeWithoutResult(transaction ->
                Assertions.assertThatThrownBy(() -> fixture.taxRateRepository.save(rate))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessage("Tax rate writes require an enclosing write transaction"));
        anotherFixture.transactionTemplate.executeWithoutResult(transaction -> {
            Assertions.assertThat(fixture.taxRateRepository.findById(rate.id())).isEmpty();
            Assertions.assertThatThrownBy(() -> fixture.taxRateRepository.save(rate))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Tax rate writes require an enclosing write transaction");
        });
    }

    @Test
    @DisplayName("任意条件・半開区間・同日安定順で検索し空ページにも総件数を保持する")
    void searchesTaxRatePages() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                PageRequest oneRow = PageRequest.of(0, 1);
                long previousTotal = fixture.taxRateRepository.findByTaxClassificationIdAndSalesFormAndEffectiveOn(
                        null, null, null, oneRow).getTotalElements();
                long previousDeliveryTotal = fixture.taxRateRepository.findByTaxClassificationIdAndSalesFormAndEffectiveOn(
                        null, SalesForm.DELIVERY, null, oneRow).getTotalElements();
                long previousChangeDayTotal = fixture.taxRateRepository.findByTaxClassificationIdAndSalesFormAndEffectiveOn(
                        null, null, CHANGE_DAY, oneRow).getTotalElements();

                UUID classificationId = registerClassification(fixture);
                UUID otherClassificationId = registerClassification(fixture);
                TaxRate first = taxRate(classificationId, SalesForm.DELIVERY, 800, FIRST_DAY, CHANGE_DAY, 2);
                TaxRate takeout = taxRate(classificationId, SalesForm.TAKEOUT, 10000, FIRST_DAY, null, 1);
                TaxRate successor = taxRate(classificationId, SalesForm.DELIVERY, 100, CHANGE_DAY, null, 0);
                TaxRate other = taxRate(otherClassificationId, SalesForm.DINE_IN, 0, FIRST_DAY, null, 0);
                insert(fixture, successor);
                insert(fixture, other);
                insert(fixture, first);
                insert(fixture, takeout);

                Page<TaxRate> firstPage = fixture.taxRateRepository.findByTaxClassificationIdAndSalesFormAndEffectiveOn(
                        classificationId, null, null, PageRequest.of(0, 2));
                List<TaxRate> firstTwo = List.of(first, takeout).stream()
                        .sorted(Comparator.comparing(taxRate -> taxRate.id().toString())).toList();
                Assertions.assertThat(firstPage.getContent()).containsExactlyElementsOf(firstTwo);
                Assertions.assertThat(firstPage.getTotalElements()).isEqualTo(3);
                Assertions.assertThat(firstPage.getTotalPages()).isEqualTo(2);

                Page<TaxRate> laterPage = fixture.taxRateRepository.findByTaxClassificationIdAndSalesFormAndEffectiveOn(
                        classificationId, null, null, PageRequest.of(1, 2));
                Assertions.assertThat(laterPage.getContent()).containsExactly(successor);
                Assertions.assertThat(laterPage.getTotalElements()).isEqualTo(3);
                Page<TaxRate> outsidePage = fixture.taxRateRepository.findByTaxClassificationIdAndSalesFormAndEffectiveOn(
                        classificationId, null, null, PageRequest.of(2, 2));
                Assertions.assertThat(outsidePage.getContent()).isEmpty();
                Assertions.assertThat(outsidePage.getTotalElements()).isEqualTo(3);
                Assertions.assertThat(outsidePage.getTotalPages()).isEqualTo(2);

                Assertions.assertThat(fixture.taxRateRepository.findByTaxClassificationIdAndSalesFormAndEffectiveOn(
                        classificationId, SalesForm.DELIVERY, FIRST_DAY, oneRow).getContent()).containsExactly(first);
                Assertions.assertThat(fixture.taxRateRepository.findByTaxClassificationIdAndSalesFormAndEffectiveOn(
                        classificationId, SalesForm.DELIVERY, CHANGE_DAY.minusDays(1), oneRow).getContent())
                        .containsExactly(first);
                Assertions.assertThat(fixture.taxRateRepository.findByTaxClassificationIdAndSalesFormAndEffectiveOn(
                        classificationId, SalesForm.DELIVERY, CHANGE_DAY, oneRow).getContent()).containsExactly(successor);
                Assertions.assertThat(fixture.taxRateRepository.findByTaxClassificationIdAndSalesFormAndEffectiveOn(
                        classificationId, SalesForm.DELIVERY, LATER_DAY, oneRow).getContent()).containsExactly(successor);
                Page<TaxRate> noMatches = fixture.taxRateRepository.findByTaxClassificationIdAndSalesFormAndEffectiveOn(
                        UUID.randomUUID(), null, null, oneRow);
                Assertions.assertThat(noMatches.getContent()).isEmpty();
                Assertions.assertThat(noMatches.getTotalElements()).isZero();
                Assertions.assertThat(fixture.taxRateRepository.findByTaxClassificationIdAndSalesFormAndEffectiveOn(
                        null, null, null, oneRow).getTotalElements()).isEqualTo(previousTotal + 4);
                Assertions.assertThat(fixture.taxRateRepository.findByTaxClassificationIdAndSalesFormAndEffectiveOn(
                        null, SalesForm.DELIVERY, null, oneRow).getTotalElements()).isEqualTo(previousDeliveryTotal + 2);
                Assertions.assertThat(fixture.taxRateRepository.findByTaxClassificationIdAndSalesFormAndEffectiveOn(
                        null, null, CHANGE_DAY, oneRow).getTotalElements()).isEqualTo(previousChangeDayTotal + 3);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    @Test
    @DisplayName("未定義のソート指定・ページなしを黙って無視しない")
    void rejectsUnsupportedPageRequests() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();
        PageRequest sorted = PageRequest.of(0, 2, Sort.by("rateBps"));

        // When・Then
        Assertions.assertThatThrownBy(() -> fixture.taxRateRepository.findByTaxClassificationIdAndSalesFormAndEffectiveOn(
                null, null, null, sorted)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> fixture.taxRateRepository.findByTaxClassificationIdAndSalesFormAndEffectiveOn(
                null, null, null, Pageable.unpaged())).isInstanceOf(IllegalArgumentException.class);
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
