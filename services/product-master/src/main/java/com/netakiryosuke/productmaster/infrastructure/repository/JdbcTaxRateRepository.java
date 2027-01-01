package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.TaxRate;
import com.netakiryosuke.productmaster.domain.repository.TaxRateRepository;
import com.netakiryosuke.productmaster.domain.valueobject.SalesForm;
import com.netakiryosuke.productmaster.infrastructure.dao.TaxRateDao;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcTaxRateRepository implements TaxRateRepository {
    private final TaxRateDao taxRateDao;

    public JdbcTaxRateRepository(TaxRateDao taxRateDao) {
        this.taxRateDao = taxRateDao;
    }

    @Override
    public Optional<TaxRate> findById(UUID taxRateId) {
        return taxRateDao.selectById(taxRateId);
    }

    @Override
    public List<TaxRate> findByTaxClassificationIdAndSalesForm(UUID taxClassificationId, SalesForm salesForm) {
        return taxRateDao.selectByTaxClassificationIdAndSalesForm(taxClassificationId, salesForm);
    }

    @Override
    public TaxRate save(TaxRate taxRate) {
        PostgresTimestamp.requirePrecision(taxRate.updatedAt());
        if (taxRate.version() == 0) {
            taxRateDao.insert(taxRate);
        } else {
            taxRateDao.update(taxRate, taxRate.version() - 1);
        }
        return taxRate;
    }
}
