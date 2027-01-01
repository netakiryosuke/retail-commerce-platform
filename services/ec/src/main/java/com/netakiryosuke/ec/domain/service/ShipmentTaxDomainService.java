package com.netakiryosuke.ec.domain.service;

import com.netakiryosuke.ec.domain.valueobject.ShipmentLineTax;
import com.netakiryosuke.ec.domain.valueobject.ShipmentTaxableLine;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public final class ShipmentTaxDomainService {
    private static final long MAX_AMOUNT = 9_007_199_254_740_991L;

    /**
     * 一注文の送料を含む全確定課税明細を受け取り、固定請求額を変更せず税率単位で一度だけ切り捨てる。
     * 税率の採用と全明細の確定は呼出元の業務処理で済ませること。
     */
    public List<ShipmentLineTax> allocateTaxes(List<ShipmentTaxableLine> taxableLines) {
        Objects.requireNonNull(taxableLines);
        if (taxableLines.isEmpty()) {
            throw new IllegalArgumentException("課税計算には明細が必要です");
        }
        Set<UUID> lineIds = new HashSet<>();
        Map<Integer, List<ShipmentTaxableLine>> linesByTaxRate = new HashMap<>();
        long chargeTotal = 0;
        for (ShipmentTaxableLine taxableLine : taxableLines) {
            if (taxableLine == null || !lineIds.add(taxableLine.lineId())) {
                throw new IllegalArgumentException("課税明細の識別子が不整合です");
            }
            chargeTotal = Math.addExact(chargeTotal, taxableLine.chargeAmount());
            if (chargeTotal > MAX_AMOUNT) {
                throw new IllegalArgumentException("請求合計が金額の上限を超えています");
            }
            linesByTaxRate.computeIfAbsent(taxableLine.taxRateBps(), ignored -> new ArrayList<>()).add(taxableLine);
        }

        List<ShipmentLineTax> allocations = new ArrayList<>();
        for (List<ShipmentTaxableLine> sameRateLines : linesByTaxRate.values()) {
            allocations.addAll(allocateAtSameRate(sameRateLines));
        }
        return allocations.stream()
                .sorted(Comparator.comparing(allocation -> allocation.taxableLine().lineId().toString()))
                .toList();
    }

    private List<ShipmentLineTax> allocateAtSameRate(List<ShipmentTaxableLine> sameRateLines) {
        long fractionalNumeratorTotal = sameRateLines.stream()
                .mapToLong(ShipmentTaxableLine::fractionalTaxNumerator).sum();
        long remainingTaxYen = fractionalNumeratorTotal / sameRateLines.getFirst().taxDenominator();
        List<ShipmentTaxableLine> rankedLines = sameRateLines.stream()
                .sorted(Comparator.comparingLong(ShipmentTaxableLine::fractionalTaxNumerator).reversed()
                        .thenComparing(line -> line.lineId().toString()))
                .toList();

        List<ShipmentLineTax> allocations = new ArrayList<>();
        for (int index = 0; index < rankedLines.size(); index++) {
            ShipmentTaxableLine taxableLine = rankedLines.get(index);
            long taxAmount = taxableLine.wholeYenTax() + (index < remainingTaxYen ? 1 : 0);
            allocations.add(new ShipmentLineTax(taxableLine, taxAmount));
        }
        return allocations;
    }
}
