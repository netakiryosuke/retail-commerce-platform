package com.netakiryosuke.core.domain.repository;

import com.netakiryosuke.core.domain.valueobject.SalesSummary;
import java.time.LocalDate;
import java.util.List;

public interface SalesSummaryRepository {
    List<SalesSummary> summarizeByMonth(LocalDate businessDateFrom, LocalDate businessDateTo);
}
