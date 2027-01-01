package com.netakiryosuke.productmaster.domain.service;

import com.netakiryosuke.productmaster.domain.entity.TaxRate;
import com.netakiryosuke.productmaster.domain.valueobject.SalesForm;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public final class TaxRateDomainService {

    /**
     * 同一税分類・販売形態の税率版集合の非重複を検証する。
     * 期間の欠損は有効税率の解決時に拒否し、ここでは補完しない。
     */
    public void validatePeriods(UUID taxClassificationId, SalesForm salesForm, List<TaxRate> taxRates) {
        validateScope(taxClassificationId, salesForm, taxRates);
        List<TaxRate> sortedTaxRates = taxRates.stream()
                .sorted(Comparator.comparing(TaxRate::effectiveFrom))
                .toList();
        for (int index = 1; index < sortedTaxRates.size(); index++) {
            if (sortedTaxRates.get(index - 1).overlaps(sortedTaxRates.get(index))) {
                throw new IllegalArgumentException("Tax rate periods overlap");
            }
        }
    }

    /**
     * 指定業務日の適用税率を一意に解決する。
     * 全履歴の非重複検証や経過措置の判定を代替しない。
     */
    public TaxRate resolveEffectiveRate(UUID taxClassificationId, SalesForm salesForm,
            LocalDate businessDate, List<TaxRate> taxRates) {
        Objects.requireNonNull(businessDate);
        validateScope(taxClassificationId, salesForm, taxRates);
        List<TaxRate> effectiveTaxRates = taxRates.stream()
                .filter(taxRate -> taxRate.isEffectiveOn(businessDate))
                .toList();
        if (effectiveTaxRates.isEmpty()) {
            throw new IllegalStateException("Effective tax rate is missing");
        }
        if (effectiveTaxRates.size() != 1) {
            throw new IllegalStateException("Effective tax rate is not unique");
        }
        return effectiveTaxRates.getFirst();
    }

    private void validateScope(UUID taxClassificationId, SalesForm salesForm, List<TaxRate> taxRates) {
        Objects.requireNonNull(taxClassificationId);
        Objects.requireNonNull(salesForm);
        Objects.requireNonNull(taxRates);
        Set<UUID> taxRateIds = new HashSet<>();
        for (TaxRate taxRate : taxRates) {
            if (taxRate == null || !taxClassificationId.equals(taxRate.taxClassificationId())
                    || salesForm != taxRate.salesForm() || !taxRateIds.add(taxRate.id())) {
                throw new IllegalArgumentException("Tax rate scope or identity is inconsistent");
            }
        }
    }
}
