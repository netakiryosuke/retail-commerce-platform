package com.netakiryosuke.core.infrastructure.repository;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import com.netakiryosuke.core.domain.valueobject.SalesGroup;
import com.netakiryosuke.core.domain.valueobject.SalesGrouping;
import com.netakiryosuke.core.domain.valueobject.SalesSummary;
import com.netakiryosuke.core.infrastructure.dao.SalesSummaryDao;
import com.netakiryosuke.core.infrastructure.dto.PeriodSalesSummaryRow;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class JdbcSalesSummaryRepositoryTest {
    private final SalesSummaryDao salesSummaryDao = Mockito.mock(SalesSummaryDao.class);
    private final JdbcSalesSummaryRepository repository = new JdbcSalesSummaryRepository(salesSummaryDao);
    private final LocalDate businessDateFrom = LocalDate.of(2027, 1, 1);
    private final LocalDate businessDateTo = LocalDate.of(2027, 1, 31);

    @Test
    @DisplayName("集計済みの整数と月キーを通常売上Domainに復元する")
    void restoresMonthlySummary() {
        // Given
        PeriodSalesSummaryRow row = new PeriodSalesSummaryRow(businessDateFrom,
                BigDecimal.valueOf(1000), BigDecimal.valueOf(-1000), BigDecimal.valueOf(300),
                BigDecimal.valueOf(30), BigDecimal.valueOf(330), BigDecimal.ZERO,
                BigDecimal.ONE, BigDecimal.ONE.negate());
        Mockito.when(salesSummaryDao.selectByMonth(businessDateFrom, businessDateTo)).thenReturn(List.of(row));

        // When
        List<SalesSummary> summaries = repository.findMonthlySummariesByBusinessDateBetween(businessDateFrom, businessDateTo);

        // Then
        Assertions.assertThat(summaries).containsExactly(new SalesSummary(
                new SalesGroup(SalesGrouping.MONTH, "2027-01", "2027年1月"),
                1000, -1000, 300, 30, 330, 0, 1, -1));
    }

    @Test
    @DisplayName("集計済みの整数と日キーを通常売上Domainに復元する")
    void restoresDailySummary() {
        // Given
        PeriodSalesSummaryRow row = new PeriodSalesSummaryRow(businessDateFrom,
                BigDecimal.valueOf(1000), BigDecimal.valueOf(-1000), BigDecimal.valueOf(300),
                BigDecimal.valueOf(30), BigDecimal.valueOf(330), BigDecimal.ZERO,
                BigDecimal.ONE, BigDecimal.ONE.negate());
        Mockito.when(salesSummaryDao.selectByDay(businessDateFrom, businessDateTo)).thenReturn(List.of(row));

        // When
        List<SalesSummary> summaries = repository.findDailySummariesByBusinessDateBetween(businessDateFrom, businessDateTo);

        // Then
        Assertions.assertThat(summaries).containsExactly(new SalesSummary(
                new SalesGroup(SalesGrouping.DAY, "2027-01-01", "2027年1月1日"),
                1000, -1000, 300, 30, 330, 0, 1, -1));
    }

    @Test
    @DisplayName("安全整数上限を超える集計値と端数のある値を成功扱いしない")
    void rejectsOutOfRangeAggregate() {
        // Given
        PeriodSalesSummaryRow oversized = new PeriodSalesSummaryRow(businessDateFrom,
                BigDecimal.valueOf(SalesNumbers.MAX).add(BigDecimal.ONE), BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ZERO);
        PeriodSalesSummaryRow fractional = new PeriodSalesSummaryRow(businessDateFrom,
                new BigDecimal("1.5"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ZERO);
        Mockito.when(salesSummaryDao.selectByMonth(businessDateFrom, businessDateTo))
                .thenReturn(List.of(oversized), List.of(fractional));

        // When・Then
        Assertions.assertThatExceptionOfType(ArithmeticException.class)
                .isThrownBy(() -> repository.findMonthlySummariesByBusinessDateBetween(businessDateFrom, businessDateTo));
        Assertions.assertThatExceptionOfType(ArithmeticException.class)
                .isThrownBy(() -> repository.findMonthlySummariesByBusinessDateBetween(businessDateFrom, businessDateTo));
    }

    @Test
    @DisplayName("安全整数上限を超える日次集計値と端数のある値を成功扱いしない")
    void rejectsOutOfRangeDailyAggregate() {
        // Given
        PeriodSalesSummaryRow oversized = new PeriodSalesSummaryRow(businessDateFrom,
                BigDecimal.valueOf(SalesNumbers.MAX).add(BigDecimal.ONE), BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ZERO);
        PeriodSalesSummaryRow fractional = new PeriodSalesSummaryRow(businessDateFrom,
                new BigDecimal("1.5"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ZERO);
        Mockito.when(salesSummaryDao.selectByDay(businessDateFrom, businessDateTo))
                .thenReturn(List.of(oversized), List.of(fractional));

        // When・Then
        Assertions.assertThatExceptionOfType(ArithmeticException.class)
                .isThrownBy(() -> repository.findDailySummariesByBusinessDateBetween(businessDateFrom, businessDateTo));
        Assertions.assertThatExceptionOfType(ArithmeticException.class)
                .isThrownBy(() -> repository.findDailySummariesByBusinessDateBetween(businessDateFrom, businessDateTo));
    }
}
