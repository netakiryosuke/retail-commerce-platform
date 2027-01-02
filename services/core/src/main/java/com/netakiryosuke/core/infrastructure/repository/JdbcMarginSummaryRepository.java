package com.netakiryosuke.core.infrastructure.repository;

import com.netakiryosuke.core.domain.repository.MarginSummaryRepository;
import com.netakiryosuke.core.domain.shared.SalesNumbers;
import com.netakiryosuke.core.domain.valueobject.MarginAmounts;
import com.netakiryosuke.core.domain.valueobject.MarginSummary;
import com.netakiryosuke.core.domain.valueobject.SalesGroup;
import com.netakiryosuke.core.domain.valueobject.SalesGrouping;
import com.netakiryosuke.core.infrastructure.dao.MarginSummaryDao;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcMarginSummaryRepository implements MarginSummaryRepository {
    private final MarginSummaryDao marginSummaryDao;

    public JdbcMarginSummaryRepository(MarginSummaryDao marginSummaryDao) {
        this.marginSummaryDao = marginSummaryDao;
    }

    @Override
    public List<MarginSummary> findMonthlySummariesByBusinessDateBetween(LocalDate businessDateFrom, LocalDate businessDateTo) {
        Objects.requireNonNull(businessDateFrom);
        Objects.requireNonNull(businessDateTo);
        if (businessDateFrom.isAfter(businessDateTo)) {
            throw new IllegalArgumentException("Invalid margin summary period");
        }
        return marginSummaryDao.selectByMonth(businessDateFrom, businessDateTo).stream()
                .map(row -> {
                    YearMonth month = YearMonth.from(row.monthStart());
                    SalesGroup group = new SalesGroup(SalesGrouping.MONTH, month.toString(),
                            month.getYear() + "年" + month.getMonthValue() + "月");
                    MarginAmounts amounts = new MarginAmounts(exactAmount(row.netProductSales()),
                            exactAmount(row.expectedCostAmount()), exactAmount(row.returnLoss()));
                    return new MarginSummary(group, amounts);
                })
                .toList();
    }

    private long exactAmount(BigDecimal amount) {
        return SalesNumbers.checked(amount.longValueExact());
    }
}
