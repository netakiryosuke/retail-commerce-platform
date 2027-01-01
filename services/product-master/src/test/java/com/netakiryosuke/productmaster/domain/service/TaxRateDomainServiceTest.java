package com.netakiryosuke.productmaster.domain.service;

import com.netakiryosuke.productmaster.domain.entity.TaxRate;
import com.netakiryosuke.productmaster.domain.valueobject.SalesForm;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TaxRateDomainServiceTest {
    private static final LocalDate FIRST_DAY = LocalDate.of(2027, 1, 1);
    private static final LocalDate CHANGE_DAY = LocalDate.of(2027, 4, 1);
    private static final LocalDate LATER_DAY = LocalDate.of(2027, 7, 1);
    private static final Instant NOW = Instant.parse("2027-03-30T15:00:00Z");
    private final UUID taxClassificationId = UUID.randomUUID();
    private final TaxRateDomainService taxRateDomainService = new TaxRateDomainService();

    @Test
    @DisplayName("順不同の隣接期間と末尾OPENを検証し元の集合を変更しない")
    void validatesAdjacentPeriods() {
        // Given
        TaxRate first = taxRate(800, FIRST_DAY, CHANGE_DAY);
        TaxRate second = taxRate(100, CHANGE_DAY, LATER_DAY);
        TaxRate open = taxRate(0, LATER_DAY, null);
        List<TaxRate> taxRates = new ArrayList<>(List.of(open, first, second));

        // When
        taxRateDomainService.validatePeriods(taxClassificationId, SalesForm.DELIVERY, taxRates);

        // Then
        Assertions.assertThat(taxRates).containsExactly(open, first, second);
    }

    @Test
    @DisplayName("全履歴の非重複検証では期間の欠損を補完しない")
    void permitsEmptyHistoryAndGapsForOverlapValidation() {
        // Given
        TaxRate first = taxRate(800, FIRST_DAY, CHANGE_DAY);
        TaxRate open = taxRate(100, LATER_DAY, null);

        // When・Then
        Assertions.assertThatCode(() -> taxRateDomainService.validatePeriods(
                taxClassificationId, SalesForm.DELIVERY, List.of())).doesNotThrowAnyException();
        Assertions.assertThatCode(() -> taxRateDomainService.validatePeriods(
                taxClassificationId, SalesForm.DELIVERY, List.of(open, first))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("同じ開始・部分重複・包含区間・OPEN後の別期間を拒否する")
    void rejectsOverlappingPeriods() {
        // Given
        TaxRate first = taxRate(800, FIRST_DAY, CHANGE_DAY);
        TaxRate sameStart = taxRate(100, FIRST_DAY, LATER_DAY);
        TaxRate partial = taxRate(100, CHANGE_DAY.minusDays(1), LATER_DAY);
        TaxRate enclosed = taxRate(100, FIRST_DAY.plusDays(1), CHANGE_DAY.minusDays(1));
        TaxRate open = taxRate(800, FIRST_DAY, null);
        TaxRate anotherOpen = taxRate(100, LATER_DAY, null);

        // When・Then
        for (List<TaxRate> taxRates : List.of(List.of(sameStart, first), List.of(partial, first),
                List.of(enclosed, first), List.of(partial, open), List.of(anotherOpen, open))) {
            Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                    taxRateDomainService.validatePeriods(taxClassificationId, SalesForm.DELIVERY, taxRates));
        }
    }

    @Test
    @DisplayName("別分類・別販売形態・重複識別子・null要素は集合境界で拒否する")
    void rejectsForeignOrDuplicateRates() {
        // Given
        TaxRate first = taxRate(800, FIRST_DAY, CHANGE_DAY);
        TaxRate otherClassification = new TaxRate(UUID.randomUUID(), UUID.randomUUID(), SalesForm.DELIVERY,
                100, CHANGE_DAY, null, 0, NOW);
        TaxRate otherSalesForm = new TaxRate(UUID.randomUUID(), taxClassificationId, SalesForm.TAKEOUT,
                100, CHANGE_DAY, null, 0, NOW);
        TaxRate duplicate = new TaxRate(first.id(), taxClassificationId, SalesForm.DELIVERY,
                100, CHANGE_DAY, null, 1, NOW);

        // When・Then
        for (List<TaxRate> taxRates : List.of(List.of(first, otherClassification), List.of(first, otherSalesForm),
                List.of(first, duplicate), Arrays.asList(first, null))) {
            Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                    taxRateDomainService.validatePeriods(taxClassificationId, SalesForm.DELIVERY, taxRates));
            Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                    taxRateDomainService.resolveEffectiveRate(
                            taxClassificationId, SalesForm.DELIVERY, CHANGE_DAY, taxRates));
        }
    }

    @Test
    @DisplayName("改定境界で旧版から新版へ切り替えゼロ税率も正当な結果として返す")
    void resolvesEffectiveRateAtBoundary() {
        // Given
        TaxRate first = taxRate(800, FIRST_DAY, CHANGE_DAY);
        TaxRate second = taxRate(100, CHANGE_DAY, LATER_DAY);
        TaxRate exempt = taxRate(0, LATER_DAY, null);
        List<TaxRate> taxRates = List.of(exempt, first, second);

        // When・Then
        Assertions.assertThat(taxRateDomainService.resolveEffectiveRate(
                taxClassificationId, SalesForm.DELIVERY, CHANGE_DAY.minusDays(1), taxRates)).isSameAs(first);
        Assertions.assertThat(taxRateDomainService.resolveEffectiveRate(
                taxClassificationId, SalesForm.DELIVERY, CHANGE_DAY, taxRates)).isSameAs(second);
        Assertions.assertThat(taxRateDomainService.resolveEffectiveRate(
                taxClassificationId, SalesForm.DELIVERY, LATER_DAY, taxRates)).isSameAs(exempt);
    }

    @Test
    @DisplayName("適用税率の欠損と複数適用を拒否して既定税率へ置き換えない")
    void rejectsMissingAndAmbiguousEffectiveRates() {
        // Given
        TaxRate first = taxRate(800, FIRST_DAY, CHANGE_DAY);
        TaxRate open = taxRate(100, LATER_DAY, null);
        TaxRate overlap = taxRate(800, LATER_DAY.minusDays(1), LATER_DAY.plusDays(1));

        // When・Then
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                taxRateDomainService.resolveEffectiveRate(
                        taxClassificationId, SalesForm.DELIVERY, CHANGE_DAY, List.of(first, open)));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                taxRateDomainService.resolveEffectiveRate(
                        taxClassificationId, SalesForm.DELIVERY, CHANGE_DAY, List.of()));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                taxRateDomainService.resolveEffectiveRate(
                        taxClassificationId, SalesForm.DELIVERY, LATER_DAY, List.of(open, overlap)));
    }

    @Test
    @DisplayName("税分類・販売形態・業務日・候補集合の欠損を拒否する")
    void rejectsMissingSelectionInputs() {
        // Given
        List<TaxRate> taxRates = List.of(taxRate(800, FIRST_DAY, null));

        // When・Then
        Assertions.assertThatNullPointerException().isThrownBy(() ->
                taxRateDomainService.resolveEffectiveRate(null, SalesForm.DELIVERY, FIRST_DAY, taxRates));
        Assertions.assertThatNullPointerException().isThrownBy(() ->
                taxRateDomainService.resolveEffectiveRate(taxClassificationId, null, FIRST_DAY, taxRates));
        Assertions.assertThatNullPointerException().isThrownBy(() ->
                taxRateDomainService.resolveEffectiveRate(taxClassificationId, SalesForm.DELIVERY, null, taxRates));
        Assertions.assertThatNullPointerException().isThrownBy(() ->
                taxRateDomainService.resolveEffectiveRate(taxClassificationId, SalesForm.DELIVERY, FIRST_DAY, null));
    }

    private TaxRate taxRate(int rateBps, LocalDate effectiveFrom, LocalDate effectiveTo) {
        return new TaxRate(UUID.randomUUID(), taxClassificationId, SalesForm.DELIVERY,
                rateBps, effectiveFrom, effectiveTo, 0, NOW);
    }
}
