package com.netakiryosuke.core.domain.repository;

import com.netakiryosuke.core.domain.valueobject.SalesSummary;
import java.time.LocalDate;
import java.util.List;

public interface SalesSummaryRepository {
    List<SalesSummary> findDailySummariesByBusinessDateBetween(LocalDate businessDateFrom, LocalDate businessDateTo);

    List<SalesSummary> findMonthlySummariesByBusinessDateBetween(LocalDate businessDateFrom, LocalDate businessDateTo);
}
