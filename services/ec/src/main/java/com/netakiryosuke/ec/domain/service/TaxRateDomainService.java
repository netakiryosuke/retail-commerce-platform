package com.netakiryosuke.ec.domain.service;

import com.netakiryosuke.ec.domain.entity.TaxRate;
import com.netakiryosuke.ec.domain.valueobject.SalesForm;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public final class TaxRateDomainService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Tokyo");

    /**
     * 同期状態を確認済みの公開税率版から通常配送の税率を特定する。
     * 注文成立後の課税時点や経過措置の確定には使用しない。
     */
    public TaxRate resolveDeliveryRate(UUID taxClassificationId, Instant evaluatedAt, List<TaxRate> taxRates) {
        Objects.requireNonNull(taxClassificationId);
        Objects.requireNonNull(evaluatedAt);
        Objects.requireNonNull(taxRates);
        LocalDate businessDate = evaluatedAt.atZone(BUSINESS_ZONE).toLocalDate();
        List<TaxRate> effectiveRates = taxRates.stream()
                .filter(taxRate -> taxClassificationId.equals(taxRate.taxClassificationId()))
                .filter(taxRate -> taxRate.salesForm() == SalesForm.DELIVERY)
                .filter(taxRate -> taxRate.isEffectiveOn(businessDate))
                .toList();
        if (effectiveRates.size() != 1) {
            throw new IllegalStateException("通常配送の適用税率が一意に確定しません");
        }
        return effectiveRates.getFirst();
    }
}
