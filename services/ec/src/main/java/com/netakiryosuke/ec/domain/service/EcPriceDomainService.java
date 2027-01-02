package com.netakiryosuke.ec.domain.service;

import com.netakiryosuke.ec.domain.entity.EcPrice;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public final class EcPriceDomainService {
    /**
     * 同一EC商品・SKUに所属する価格版の集合を検証する。
     * 期間の欠損は販売時の有効価格判定で扱い、ここでは埋め合わせない。
     */
    public void validatePeriods(UUID ecProductId, UUID skuId, List<EcPrice> prices) {
        Objects.requireNonNull(ecProductId);
        Objects.requireNonNull(skuId);
        Objects.requireNonNull(prices);
        Set<UUID> priceIds = new HashSet<>();
        for (EcPrice ecPrice : prices) {
            if (ecPrice == null || !ecProductId.equals(ecPrice.ecProductId())
                    || !skuId.equals(ecPrice.skuId()) || !priceIds.add(ecPrice.id())) {
                throw new IllegalArgumentException("EC価格版の所属または識別子が不整合です");
            }
        }

        List<EcPrice> sortedPrices = prices.stream()
                .sorted(Comparator.comparing(EcPrice::effectiveFrom)).toList();
        for (int index = 1; index < sortedPrices.size(); index++) {
            EcPrice preceding = sortedPrices.get(index - 1);
            EcPrice following = sortedPrices.get(index);
            if (preceding.effectiveTo() == null || following.effectiveFrom().isBefore(preceding.effectiveTo())) {
                throw new IllegalArgumentException("EC価格版の適用期間が重複しています");
            }
        }
    }

    public EcPrice resolveEffectivePrice(UUID ecProductId, UUID skuId, Instant effectiveAt, List<EcPrice> prices) {
        Objects.requireNonNull(effectiveAt);
        validatePeriods(ecProductId, skuId, prices);
        List<EcPrice> effectivePrices = prices.stream()
                .filter(ecPrice -> ecPrice.isEffectiveAt(effectiveAt))
                .toList();
        if (effectivePrices.size() != 1) {
            throw new IllegalStateException("適用可能なEC価格版がありません");
        }
        return effectivePrices.getFirst();
    }
}
