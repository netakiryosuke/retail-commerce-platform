package com.netakiryosuke.core.domain.repository;

import com.netakiryosuke.core.domain.valueobject.MarginSummary;
import java.time.LocalDate;
import java.util.List;

public interface MarginSummaryRepository {
    List<MarginSummary> findDailySummariesByBusinessDateBetween(LocalDate businessDateFrom, LocalDate businessDateTo);

    List<MarginSummary> findMonthlySummariesByBusinessDateBetween(LocalDate businessDateFrom, LocalDate businessDateTo);
}
