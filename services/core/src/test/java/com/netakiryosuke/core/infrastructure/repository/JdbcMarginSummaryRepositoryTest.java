package com.netakiryosuke.core.infrastructure.repository;

import com.netakiryosuke.core.domain.shared.SalesNumbers;
import com.netakiryosuke.core.domain.valueobject.MarginAmounts;
import com.netakiryosuke.core.domain.valueobject.MarginSummary;
import com.netakiryosuke.core.domain.valueobject.SalesGroup;
import com.netakiryosuke.core.domain.valueobject.SalesGrouping;
import com.netakiryosuke.core.infrastructure.dao.MarginSummaryDao;
import com.netakiryosuke.core.infrastructure.dto.PeriodMarginSummaryRow;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class JdbcMarginSummaryRepositoryTest {
    private final MarginSummaryDao marginSummaryDao = Mockito.mock(MarginSummaryDao.class);
    private final JdbcMarginSummaryRepository repository = new JdbcMarginSummaryRepository(marginSummaryDao);
    private final LocalDate businessDateFrom = LocalDate.of(2027, 1, 1);
    private final LocalDate businessDateTo = LocalDate.of(2027, 1, 31);

    @Test
    @DisplayName("返品のみの月の純想定原価・利益・再販不可返品損失を赤伝符号のまま復元する")
    void restoresMonthlyMargin() {
        // Given
        PeriodMarginSummaryRow row = new PeriodMarginSummaryRow(businessDateFrom,
                BigDecimal.valueOf(-1000), BigDecimal.valueOf(-600), BigDecimal.valueOf(600));
        Mockito.when(marginSummaryDao.selectByMonth(businessDateFrom, businessDateTo)).thenReturn(List.of(row));

        // When
        List<MarginSummary> summaries = repository.findMonthlySummariesByBusinessDateBetween(businessDateFrom, businessDateTo);

        // Then
        Assertions.assertThat(summaries).containsExactly(new MarginSummary(
                new SalesGroup(SalesGrouping.MONTH, "2027-01", "2027年1月"),
                new MarginAmounts(-1000, -600, 600)));
        Assertions.assertThat(summaries.getFirst().amounts().expectedGrossProfit()).isEqualTo(-400);
        Assertions.assertThat(summaries.getFirst().amounts().expectedProfitAfterLoss()).isEqualTo(-1000);
    }

    @Test
    @DisplayName("返品のみの日の純想定原価・利益・再販不可返品損失を赤伝符号のまま復元する")
    void restoresDailyMargin() {
        // Given
        PeriodMarginSummaryRow row = new PeriodMarginSummaryRow(businessDateFrom,
                BigDecimal.valueOf(-1000), BigDecimal.valueOf(-600), BigDecimal.valueOf(600));
        Mockito.when(marginSummaryDao.selectByDay(businessDateFrom, businessDateTo)).thenReturn(List.of(row));

        // When
        List<MarginSummary> summaries = repository.findDailySummariesByBusinessDateBetween(businessDateFrom, businessDateTo);

        // Then
        Assertions.assertThat(summaries).containsExactly(new MarginSummary(
                new SalesGroup(SalesGrouping.DAY, "2027-01-01", "2027年1月1日"),
                new MarginAmounts(-1000, -600, 600)));
        Assertions.assertThat(summaries.getFirst().amounts().expectedGrossProfit()).isEqualTo(-400);
        Assertions.assertThat(summaries.getFirst().amounts().expectedProfitAfterLoss()).isEqualTo(-1000);
    }

    @Test
    @DisplayName("範囲外・端数・導出利益の範囲外を成功扱いにしない")
    void rejectsOutOfRangeAggregate() {
        // Given
        PeriodMarginSummaryRow oversized = new PeriodMarginSummaryRow(businessDateFrom,
                BigDecimal.ZERO, BigDecimal.valueOf(SalesNumbers.MAX).add(BigDecimal.ONE), BigDecimal.ZERO);
        PeriodMarginSummaryRow fractional = new PeriodMarginSummaryRow(businessDateFrom,
                BigDecimal.ZERO, new BigDecimal("1.5"), BigDecimal.ZERO);
        PeriodMarginSummaryRow profitOverflow = new PeriodMarginSummaryRow(businessDateFrom,
                BigDecimal.valueOf(SalesNumbers.MAX), BigDecimal.ONE.negate(), BigDecimal.ZERO);
        Mockito.when(marginSummaryDao.selectByMonth(businessDateFrom, businessDateTo))
                .thenReturn(List.of(oversized), List.of(fractional), List.of(profitOverflow));

        // When・Then
        Assertions.assertThatExceptionOfType(ArithmeticException.class)
                .isThrownBy(() -> repository.findMonthlySummariesByBusinessDateBetween(businessDateFrom, businessDateTo));
        Assertions.assertThatExceptionOfType(ArithmeticException.class)
                .isThrownBy(() -> repository.findMonthlySummariesByBusinessDateBetween(businessDateFrom, businessDateTo));
        Assertions.assertThatExceptionOfType(ArithmeticException.class)
                .isThrownBy(() -> repository.findMonthlySummariesByBusinessDateBetween(businessDateFrom, businessDateTo));
    }

    @Test
    @DisplayName("日次範囲外・端数・導出利益の範囲外を成功扱いにしない")
    void rejectsOutOfRangeDailyAggregate() {
        // Given
        PeriodMarginSummaryRow oversized = new PeriodMarginSummaryRow(businessDateFrom,
                BigDecimal.ZERO, BigDecimal.valueOf(SalesNumbers.MAX).add(BigDecimal.ONE), BigDecimal.ZERO);
        PeriodMarginSummaryRow fractional = new PeriodMarginSummaryRow(businessDateFrom,
                BigDecimal.ZERO, new BigDecimal("1.5"), BigDecimal.ZERO);
        PeriodMarginSummaryRow profitOverflow = new PeriodMarginSummaryRow(businessDateFrom,
                BigDecimal.valueOf(SalesNumbers.MAX), BigDecimal.ONE.negate(), BigDecimal.ZERO);
        Mockito.when(marginSummaryDao.selectByDay(businessDateFrom, businessDateTo))
                .thenReturn(List.of(oversized), List.of(fractional), List.of(profitOverflow));

        // When・Then
        Assertions.assertThatExceptionOfType(ArithmeticException.class)
                .isThrownBy(() -> repository.findDailySummariesByBusinessDateBetween(businessDateFrom, businessDateTo));
        Assertions.assertThatExceptionOfType(ArithmeticException.class)
                .isThrownBy(() -> repository.findDailySummariesByBusinessDateBetween(businessDateFrom, businessDateTo));
        Assertions.assertThatExceptionOfType(ArithmeticException.class)
                .isThrownBy(() -> repository.findDailySummariesByBusinessDateBetween(businessDateFrom, businessDateTo));
    }
}
