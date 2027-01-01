package com.netakiryosuke.productmaster.domain.repository;

import com.netakiryosuke.productmaster.domain.entity.TaxRate;
import com.netakiryosuke.productmaster.domain.valueobject.SalesForm;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TaxRateRepository {
    Optional<TaxRate> findById(UUID taxRateId);

    List<TaxRate> findByTaxClassificationIdAndSalesForm(UUID taxClassificationId, SalesForm salesForm);

    TaxRate save(TaxRate taxRate);
}
