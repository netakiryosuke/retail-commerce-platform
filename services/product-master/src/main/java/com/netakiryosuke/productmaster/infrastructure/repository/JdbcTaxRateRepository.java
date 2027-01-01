package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.TaxRate;
import com.netakiryosuke.productmaster.domain.repository.TaxRateRepository;
import com.netakiryosuke.productmaster.domain.valueobject.SalesForm;
import com.netakiryosuke.productmaster.infrastructure.dao.TaxRateDao;
import com.netakiryosuke.productmaster.infrastructure.dao.TaxRateSearchRow;
import jakarta.validation.ConstraintViolationException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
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
    public Page<TaxRate> findByTaxClassificationIdAndSalesFormAndEffectiveOn(
            UUID taxClassificationId, SalesForm salesForm, LocalDate effectiveOn, Pageable pageable) {
        if (pageable.isUnpaged() || pageable.getSort().isSorted()) {
            throw new IllegalArgumentException("Tax rate search requires pagination without custom sort");
        }
        List<TaxRateSearchRow> rows = taxRateDao.selectPage(taxClassificationId, salesForm, effectiveOn,
                pageable.getPageSize(), pageable.getOffset());
        if (rows.isEmpty()) {
            throw new IllegalStateException("Tax rate page count is missing");
        }
        List<TaxRate> taxRates = new ArrayList<>();
        for (TaxRateSearchRow row : rows) {
            if (row.id() != null) {
                try {
                    taxRates.add(new TaxRate(row.id(), row.taxClassificationId(), SalesForm.valueOf(row.salesForm()),
                            row.rateBps(), row.effectiveFrom(), row.effectiveTo(), row.version(),
                            row.updatedAt().toInstant()));
                } catch (IllegalArgumentException | ConstraintViolationException | NullPointerException exception) {
                    throw new IllegalStateException("Stored tax rate is invalid", exception);
                }
            }
        }
        return new PageImpl<>(taxRates, pageable, rows.getFirst().totalElements());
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
