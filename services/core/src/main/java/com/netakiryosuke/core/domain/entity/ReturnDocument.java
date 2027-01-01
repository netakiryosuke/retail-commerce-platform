package com.netakiryosuke.core.domain.entity;

import com.netakiryosuke.core.domain.validation.DomainValidator;
import com.netakiryosuke.core.domain.valueobject.LedgerAmounts;
import com.netakiryosuke.core.domain.valueobject.PostingTime;
import com.netakiryosuke.core.domain.valueobject.SaleLineType;
import com.netakiryosuke.core.domain.shared.SalesIdentifier;
import com.netakiryosuke.core.domain.shared.SalesNumbers;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public record ReturnDocument(
        @NotNull
        UUID id,
        @NotNull
        UUID saleDocumentId,
        @NotNull
        UUID orderId,
        @NotNull
        UUID originalShipmentId,
        @NotNull
        UUID sourceReturnId,
        @NotNull
        UUID eventId,
        @NotNull
        @Valid
        PostingTime postingTime,
        @NotNull
        @Valid
        LedgerAmounts signedAmounts,
        @NotEmpty
        List<@NotNull @Valid ReturnLine> lines) {

    public ReturnDocument(UUID id, UUID saleDocumentId, UUID orderId, UUID originalShipmentId,
            UUID sourceReturnId, UUID eventId, PostingTime postingTime, LedgerAmounts signedAmounts,
            List<ReturnLine> lines) {
        this.id = id;
        this.saleDocumentId = saleDocumentId;
        this.orderId = orderId;
        this.originalShipmentId = originalShipmentId;
        this.sourceReturnId = sourceReturnId;
        this.eventId = eventId;
        this.postingTime = postingTime;
        this.signedAmounts = signedAmounts;
        this.lines = lines == null ? null : Collections.unmodifiableList(new ArrayList<>(lines));
        DomainValidator.validate(this);
        Set<UUID> ids = new HashSet<>();
        Set<UUID> sourceIds = new HashSet<>();
        LedgerAmounts sum = LedgerAmounts.zero();
        boolean shippingLineSeen = false;
        for (ReturnLine line : this.lines) {
            if (!ids.add(line.id()) || !sourceIds.add(line.saleLineId())) {
                throw new IllegalArgumentException("Duplicate return line");
            }
            if (line.lineType() == SaleLineType.SHIPPING) {
                if (shippingLineSeen) {
                    throw new IllegalArgumentException("Duplicate shipping line");
                }
                shippingLineSeen = true;
            }
            sum = sum.plus(line.signedAmounts());
        }
        if (!sum.equals(signedAmounts)) {
            throw new IllegalArgumentException("Return document totals differ from lines");
        }
        validateDerivedTotals();
    }

    private void validateDerivedTotals() {
        costAmount();
        returnLoss();
        usedPointsReturned();
        earnedPointsRevoked();
    }

    public static ReturnDocument post(UUID id, UUID saleDocumentId, UUID orderId, UUID originalShipmentId,
            UUID sourceReturnId, UUID eventId, PostingTime postingTime, LedgerAmounts signedAmounts,
            List<ReturnLine> lines, SaleDocument original, List<ReturnDocument> previousReturns) {
        ReturnDocument document = new ReturnDocument(id, saleDocumentId, orderId, originalShipmentId,
                sourceReturnId, eventId, postingTime, signedAmounts, lines);
        SalesIdentifier.requireNewId(id);
        document.lines.forEach(line -> SalesIdentifier.requireNewId(line.id()));
        document.validateAgainst(original, previousReturns);
        return document;
    }

    public long costAmount() {
        return lines.stream().mapToLong(ReturnLine::signedCostAmount).reduce(0, SalesNumbers::add);
    }

    public long returnLoss() {
        return lines.stream().mapToLong(ReturnLine::returnLoss).reduce(0, SalesNumbers::add);
    }

    public long usedPointsReturned() {
        return lines.stream().mapToLong(ReturnLine::usedPointsReturned).reduce(0, SalesNumbers::add);
    }

    public long earnedPointsRevoked() {
        return lines.stream().mapToLong(ReturnLine::earnedPointsRevoked).reduce(0, SalesNumbers::add);
    }

    public void validateAgainst(SaleDocument original, List<ReturnDocument> previousReturns) {
        Map<UUID, SaleLine> originals = new HashMap<>();
        original.lines().forEach(line -> originals.put(line.id(), line));
        Map<UUID, ReturnTotals> returned = new HashMap<>();
        Set<UUID> returnIds = new HashSet<>();
        Set<UUID> eventIds = new HashSet<>();
        Set<UUID> documentIds = new HashSet<>();
        Set<UUID> returnLineIds = new HashSet<>();
        eventIds.add(original.eventId());
        List<ReturnDocument> ordered = new ArrayList<>(previousReturns);
        ordered.add(this);
        for (ReturnDocument document : ordered) {
            document.verifyOriginal(original);
            if (!returnIds.add(document.sourceReturnId()) || !eventIds.add(document.eventId())
                    || !documentIds.add(document.id())) {
                throw new IllegalArgumentException("Duplicate return posting");
            }
            for (ReturnLine line : document.lines()) {
                SaleLine saleLine = originals.get(line.saleLineId());
                if (saleLine == null || !returnLineIds.add(line.id())) {
                    throw new IllegalArgumentException("Unmatched return line");
                }
                ReturnTotals prior = returned.getOrDefault(saleLine.id(), ReturnTotals.empty());
                returned.put(saleLine.id(), prior.apply(line, saleLine));
            }
        }
    }

    private void verifyOriginal(SaleDocument original) {
        if (!saleDocumentId.equals(original.id()) || !orderId.equals(original.orderId())
                || !originalShipmentId.equals(original.sourceShipmentId())
                || postingTime.occurredAt().isBefore(original.postingTime().occurredAt())
                || postingTime.postedAt().isBefore(original.postingTime().postedAt())) {
            throw new IllegalArgumentException("Unmatched original sale");
        }
    }

    private record ReturnTotals(long quantity, LedgerAmounts amounts, long cost, long usedPoints, long earnedPoints) {

        static ReturnTotals empty() {
            return new ReturnTotals(0, LedgerAmounts.zero(), 0, 0, 0);
        }

        ReturnTotals apply(ReturnLine line, SaleLine original) {
            long currentQuantity = -line.signedQuantity();
            if (!line.originalLineId().equals(original.sourceLineId()) || line.lineType() != original.lineType()
                    || line.taxRateBasisPoints() != original.taxRateBasisPoints()
                    || currentQuantity > original.quantity() - quantity) {
                throw new IllegalArgumentException("Return exceeds or conflicts with original line");
            }
            long expectedCost = original.cost() == null ? 0 : original.cost().costFor(currentQuantity);
            long expectedLoss = original.cost() == null ? 0
                    : original.cost().costFor(currentQuantity - line.resellableQuantity());
            if (-line.signedCostAmount() != expectedCost || line.returnLoss() != expectedLoss) {
                throw new IllegalArgumentException("Return cost differs from fixed original version");
            }
            long nextQuantity = quantity + currentQuantity;
            if (line.usedPointsReturned() != allocated(original.usedPoints(), original.quantity(), nextQuantity)
                    - allocated(original.usedPoints(), original.quantity(), quantity)
                    || line.earnedPointsRevoked() != allocated(original.earnedPoints(), original.quantity(), nextQuantity)
                    - allocated(original.earnedPoints(), original.quantity(), quantity)) {
                throw new IllegalArgumentException("Return points differ from original allocation");
            }
            LedgerAmounts nextAmounts = amounts.plus(line.signedAmounts().reverse());
            long nextCost = SalesNumbers.add(cost, expectedCost);
            long nextUsed = SalesNumbers.add(usedPoints, line.usedPointsReturned());
            long nextEarned = SalesNumbers.add(earnedPoints, line.earnedPointsRevoked());
            if (nextAmounts.exceeds(original.amounts()) || nextCost > original.costAmount()
                    || nextUsed > original.usedPoints() || nextEarned > original.earnedPoints()
                    || (nextQuantity == original.quantity() && !nextAmounts.equals(original.amounts()))) {
                throw new IllegalArgumentException("Cumulative refund differs from original allocation");
            }
            return new ReturnTotals(nextQuantity, nextAmounts, nextCost, nextUsed, nextEarned);
        }

        private static long allocated(long total, long quantity, long count) {
            return SalesNumbers.add(SalesNumbers.multiply(total / quantity, count), Math.min(count, total % quantity));
        }
    }
}
