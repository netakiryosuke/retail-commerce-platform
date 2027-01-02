package com.netakiryosuke.ec.domain.repository;

import com.netakiryosuke.ec.domain.entity.TaxRate;
import java.util.List;
import java.util.UUID;

public interface TaxRateRepository {
    List<TaxRate> findByTaxClassificationId(UUID taxClassificationId);
}
