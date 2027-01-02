package com.netakiryosuke.core.infrastructure.repository;

import com.netakiryosuke.core.domain.repository.SalesSummaryRepository;
import com.netakiryosuke.core.domain.shared.SalesNumbers;
import com.netakiryosuke.core.domain.valueobject.SalesGroup;
import com.netakiryosuke.core.domain.valueobject.SalesGrouping;
import com.netakiryosuke.core.domain.valueobject.SalesSummary;
import com.netakiryosuke.core.infrastructure.dao.SalesSummaryDao;
import com.netakiryosuke.core.infrastructure.dto.PeriodSalesSummaryRow;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcSalesSummaryRepository implements SalesSummaryRepository {
    private final SalesSummaryDao salesSummaryDao;

    public JdbcSalesSummaryRepository(SalesSummaryDao salesSummaryDao) {
        this.salesSummaryDao = salesSummaryDao;
    }

    @Override
    public List<SalesSummary> findDailySummariesByBusinessDateBetween(LocalDate businessDateFrom, LocalDate businessDateTo) {
        validatePeriod(businessDateFrom, businessDateTo);
        return salesSummaryDao.selectByDay(businessDateFrom, businessDateTo).stream()
                .map(row -> {
                    LocalDate day = row.periodStart();
                    SalesGroup group = new SalesGroup(SalesGrouping.DAY, day.toString(),
                            day.getYear() + "年" + day.getMonthValue() + "月" + day.getDayOfMonth() + "日");
                    return restore(row, group);
                })
                .toList();
    }

    @Override
    public List<SalesSummary> findMonthlySummariesByBusinessDateBetween(LocalDate businessDateFrom, LocalDate businessDateTo) {
        validatePeriod(businessDateFrom, businessDateTo);
        return salesSummaryDao.selectByMonth(businessDateFrom, businessDateTo).stream()
                .map(row -> {
                    YearMonth month = YearMonth.from(row.periodStart());
                    SalesGroup group = new SalesGroup(SalesGrouping.MONTH, month.toString(),
                            month.getYear() + "年" + month.getMonthValue() + "月");
                    return restore(row, group);
                })
                .toList();
    }

    private void validatePeriod(LocalDate businessDateFrom, LocalDate businessDateTo) {
        Objects.requireNonNull(businessDateFrom);
        Objects.requireNonNull(businessDateTo);
        if (businessDateFrom.isAfter(businessDateTo)) {
            throw new IllegalArgumentException("Invalid sales summary period");
        }
    }

    private SalesSummary restore(PeriodSalesSummaryRow row, SalesGroup group) {
        return new SalesSummary(group, exactAmount(row.saleNetAmount()), exactAmount(row.returnNetAmount()),
                exactAmount(row.shippingNetAmount()), exactAmount(row.taxAmount()), exactAmount(row.cardAmount()),
                exactAmount(row.pointDiscountAmount()), exactAmount(row.soldQuantity()), exactAmount(row.returnedQuantity()));
    }

    private long exactAmount(BigDecimal amount) {
        return SalesNumbers.checked(amount.longValueExact());
    }
}
