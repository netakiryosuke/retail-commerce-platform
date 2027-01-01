package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.TaxRate;
import com.netakiryosuke.productmaster.domain.valueobject.SalesForm;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface TaxRateRepository {
    Optional<TaxRate> findById(UUID taxRateId);

    List<TaxRate> findByTaxClassificationIdAndSalesForm(UUID taxClassificationId, SalesForm salesForm);

    Page<TaxRate> findByTaxClassificationIdAndSalesFormAndEffectiveOn(
            UUID taxClassificationId, SalesForm salesForm, LocalDate effectiveOn, Pageable pageable);

    TaxRate save(TaxRate taxRate);
}
