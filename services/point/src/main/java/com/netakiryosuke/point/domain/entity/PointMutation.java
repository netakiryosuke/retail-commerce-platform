package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.validation.DomainValidator;
import com.netakiryosuke.point.domain.shared.PointAmounts;
import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import com.netakiryosuke.point.domain.valueobject.AdjustmentKind;
import com.netakiryosuke.point.domain.valueobject.PointAccountState;
import com.netakiryosuke.point.domain.valueobject.PointReservationState;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public record PointMutation(
        @NotNull
        PointAccount before,
        @NotNull
        PointAccount account,
        @NotNull
        List<@NotNull @Valid PointLedgerDelta> ledger,
        AdjustmentKind adjustmentKind) {

    public PointMutation(PointAccount before, PointAccount account, List<PointLedgerDelta> ledger) {
        this(before, account, ledger, null);
    }

    public PointMutation(PointAccount before, PointAccount account, List<PointLedgerDelta> ledger,
            AdjustmentKind adjustmentKind) {
        this.before = before;
        this.account = account;
        this.ledger = ledger == null ? null : Collections.unmodifiableList(new ArrayList<>(ledger));
        this.adjustmentKind = adjustmentKind;
        DomainValidator.validate(this);
        verifyOperationShape();
        verifyLedger();
        verifyMetadata();
    }

    @Override
    public String toString() {
        return "PointMutation[redacted]";
    }

    private void verifyOperationShape() {
        if (ledger.size() > 3
                || (adjustmentKind != null) != ledger.stream().anyMatch(delta -> delta.kind() == PointTransactionKind.ADJUST)) {
            throw invalidLedger();
        }
        if (ledger.isEmpty()) {
            return;
        }
        PointLedgerDelta first = ledger.getFirst();
        if (ledger.stream().anyMatch(entry -> !entry.occurredAt().equals(first.occurredAt()))) {
            throw invalidLedger();
        }
        int start = first.kind() == PointTransactionKind.EXPIRE && ledger.size() > 1 ? 1 : 0;
        PointTransactionKind action = ledger.get(start).kind();
        int remaining = ledger.size() - start;
        if ((start != 0 && action == PointTransactionKind.EXPIRE) || remaining > 2
                || (remaining == 2 && ((action != PointTransactionKind.RETURN && action != PointTransactionKind.RELEASE)
                    || ledger.getLast().kind() != PointTransactionKind.EXPIRE))) {
            throw invalidLedger();
        }
    }

    private void verifyMetadata() {
        if (before.state() == PointAccountState.CLOSED) {
            if (!before.equals(account) || !ledger.isEmpty()) {
                throw invalidLedger();
            }
            return;
        }
        if (before.state() != account.state()) {
            verifyClosureMetadata();
            return;
        }
        List<PointValidityPeriod> periods = new ArrayList<>(before.validityPeriods());
        List<PointReservation> reservations = new ArrayList<>(before.reservations());
        Long epoch = before.currentEpoch();
        long expectedVersion = before.version();
        long available = before.availablePrincipal();
        if (ledger.isEmpty()) {
            expectedVersion += verifyBindingOnly(reservations, null);
        } else {
            PointLedgerDelta first = ledger.getFirst();
            Instant now = first.occurredAt();
            PointValidityPeriod current = findPeriod(periods, epoch);
            int actionIndex = 0;
            boolean expiryDue = current != null && current.closedAt() == null && current.isExpiredAt(now);
            if (expiryDue) {
                if (first.kind() != PointTransactionKind.EXPIRE || !Objects.equals(first.epoch(), epoch)
                        || first.balanceDelta() != -available || first.availablePrincipalDelta() != -available
                        || !first.principalChanges().isEmpty()) {
                    throw invalidLedger();
                }
                PointValidityPeriod closed = current.close(now);
                periods.set(periods.indexOf(current), closed);
                current = closed;
                available = 0;
                expectedVersion++;
                actionIndex++;
            } else if (first.kind() == PointTransactionKind.EXPIRE) {
                throw invalidLedger();
            }
            if (actionIndex == ledger.size()) {
                expectedVersion += verifyBindingOnly(reservations, now);
            } else {
                if (before.state() != PointAccountState.ACTIVE) {
                    throw invalidLedger();
                }
                PointLedgerDelta action = ledger.get(actionIndex);
                epoch = verifyAction(action, actionIndex, periods, reservations, current, epoch, available);
                expectedVersion++;
            }
        }
        if (!Objects.equals(epoch, account.currentEpoch()) || expectedVersion != account.version()
                || !periods.equals(account.validityPeriods()) || !reservations.equals(account.reservations())) {
            throw invalidLedger();
        }
    }

    private void verifyClosureMetadata() {
        boolean committing = before.state() == PointAccountState.PREPARED && account.state() == PointAccountState.CLOSED;
        boolean preparing = before.state() == PointAccountState.ACTIVE && account.state() == PointAccountState.PREPARED;
        boolean aborting = before.state() == PointAccountState.PREPARED && account.state() == PointAccountState.ACTIVE;
        if ((!committing && !preparing && !aborting) || before.reserved() != 0
                || !before.reservations().equals(account.reservations())
                || !Objects.equals(before.currentEpoch(), account.currentEpoch()) || adjustmentKind != null) {
            throw invalidLedger();
        }
        List<PointValidityPeriod> periods = new ArrayList<>(before.validityPeriods());
        long expectedVersion = Math.incrementExact(before.version());
        int actionIndex = 0;
        PointValidityPeriod current = findPeriod(periods, before.currentEpoch());
        if (!ledger.isEmpty()) {
            Instant now = ledger.getFirst().occurredAt();
            if (current != null && (now.isBefore(current.openedAt())
                    || PointValidityPeriod.businessDate(now).isBefore(current.lastEarnedOn())
                    || (current.closedAt() != null && now.isBefore(current.closedAt())))) {
                throw invalidLedger();
            }
            if (current != null && current.closedAt() == null && current.isExpiredAt(now)) {
                PointLedgerDelta expiry = ledger.getFirst();
                if (expiry.kind() != PointTransactionKind.EXPIRE || !Objects.equals(expiry.epoch(), before.currentEpoch())
                        || expiry.balanceDelta() != -before.availablePrincipal()
                        || expiry.availablePrincipalDelta() != -before.availablePrincipal()
                        || !expiry.principalChanges().isEmpty()) {
                    throw invalidLedger();
                }
                periods.set(periods.indexOf(current), current.close(now));
                expectedVersion = Math.incrementExact(expectedVersion);
                actionIndex++;
            }
        }
        if (committing) {
            if (ledger.size() != actionIndex + 1) {
                throw invalidLedger();
            }
            PointLedgerDelta settlement = ledger.get(actionIndex);
            if (settlement.kind() != PointTransactionKind.WITHDRAW_SETTLE
                    || !Objects.equals(settlement.epoch(), before.currentEpoch())) {
                throw invalidLedger();
            }
        } else if (ledger.size() != actionIndex) {
            throw invalidLedger();
        }
        if (account.version() != expectedVersion || !periods.equals(account.validityPeriods())) {
            throw invalidLedger();
        }
    }

    private Long verifyAction(PointLedgerDelta action, int actionIndex, List<PointValidityPeriod> periods,
            List<PointReservation> reservations, PointValidityPeriod current, Long epoch, long available) {
        Instant now = action.occurredAt();
        switch (action.kind()) {
            case EARN -> {
                if (current == null || current.closedAt() != null) {
                    epoch = current == null ? 1L : Math.incrementExact(current.epoch());
                    periods.add(PointValidityPeriod.open(epoch, now));
                } else {
                    periods.set(periods.indexOf(current), current.extend(now));
                }
                verifyEpoch(action, epoch);
                verifyCredit(action, before.realizedDebt());
            }
            case RESERVE -> {
                verifyEpoch(action, epoch);
                verifyNewReservation(reservations, action, current, available);
            }
            case REVOKE -> {
                verifyEpoch(action, epoch);
                verifyRevocation(reservations, action, available);
            }
            case CONSUME, RELEASE -> verifyCompletion(reservations, action, actionIndex, current, available);
            case RETURN -> {
                PointValidityPeriod source = findPeriod(periods, action.epoch());
                if (source == null || now.isBefore(source.openedAt())) {
                    throw invalidLedger();
                }
                if (source.closedAt() == null) {
                    if (!Objects.equals(epoch, action.epoch()) || actionIndex + 1 != ledger.size()) {
                        throw invalidLedger();
                    }
                    verifyCredit(action, before.realizedDebt());
                } else if (actionIndex + 2 != ledger.size() || !isClosedReturn(action, ledger.getLast())) {
                    throw invalidLedger();
                }
            }
            case ADJUST -> {
                if (adjustmentKind == AdjustmentKind.NEW_EARN) {
                    if (action.balanceDelta() <= 0) {
                        throw invalidLedger();
                    }
                    if (current == null || current.closedAt() != null) {
                        epoch = current == null ? 1L : Math.incrementExact(current.epoch());
                        periods.add(PointValidityPeriod.open(epoch, now));
                    } else {
                        periods.set(periods.indexOf(current), current.extend(now));
                    }
                    verifyCredit(action, before.realizedDebt());
                } else {
                    if (current == null || current.closedAt() != null || current.isExpiredAt(now)
                            || now.isBefore(current.openedAt())) {
                        throw invalidLedger();
                    }
                    if (action.balanceDelta() > 0) {
                        verifyCredit(action, before.realizedDebt());
                    } else {
                        verifyRevocation(reservations, action, available);
                    }
                }
                verifyEpoch(action, epoch);
            }
            case EXPIRE, WITHDRAW_SETTLE -> throw invalidLedger();
        }
        return epoch;
    }

    private static PointValidityPeriod findPeriod(List<PointValidityPeriod> periods, Long epoch) {
        if (epoch == null) {
            return null;
        }
        return periods.stream().filter(period -> period.epoch() == epoch.longValue()).findFirst().orElse(null);
    }

    private static void verifyEpoch(PointLedgerDelta action, Long epoch) {
        if (!Objects.equals(action.epoch(), epoch)) {
            throw invalidLedger();
        }
    }

    private long verifyBindingOnly(List<PointReservation> reservations, Instant now) {
        if (reservations.equals(account.reservations())) {
            return 0;
        }
        PointReservation previous = singleChangedReservation(reservations);
        PointReservation proposed = account.reservations().get(reservations.indexOf(previous));
        if (before.state() != PointAccountState.ACTIVE || previous.state() != PointReservationState.HELD
                || previous.orderId() != null || proposed.orderId() == null
                || (now != null && now.isBefore(previous.reservedAt()))) {
            throw invalidLedger();
        }
        PointReservation bound = previous.bindOrder(proposed.orderId());
        if (!bound.equals(proposed)) {
            throw invalidLedger();
        }
        reservations.set(reservations.indexOf(previous), bound);
        return 1;
    }

    private PointReservation singleChangedReservation(List<PointReservation> reservations) {
        if (reservations.size() != account.reservations().size()) {
            throw invalidLedger();
        }
        PointReservation changed = null;
        for (int index = 0; index < reservations.size(); index++) {
            PointReservation previous = reservations.get(index);
            if (!previous.equals(account.reservations().get(index))) {
                if (changed != null) {
                    throw invalidLedger();
                }
                changed = previous;
            }
        }
        if (changed == null) {
            throw invalidLedger();
        }
        return changed;
    }

    private void verifyNewReservation(List<PointReservation> reservations, PointLedgerDelta action,
            PointValidityPeriod current, long available) {
        if (current == null || current.closedAt() != null || account.reservations().size() != reservations.size() + 1) {
            throw invalidLedger();
        }
        PointReservation added = account.reservations().getLast();
        long amount = action.reservedDelta();
        long effectiveBalance = before.balance() - (before.availablePrincipal() - available);
        if (added.id().version() != 7 || added.id().variant() != 2
                || added.state() != PointReservationState.HELD || added.orderId() != null || added.version() != 0
                || !added.reservedAt().equals(action.occurredAt()) || added.epoch() != current.epoch()
                || added.amount() != amount || added.protectedPrincipal() != amount
                || amount > Math.max(0, effectiveBalance - before.reserved())) {
            throw invalidLedger();
        }
        reservations.add(added);
    }

    private void verifyRevocation(List<PointReservation> reservations, PointLedgerDelta action, long available) {
        long amount = -action.balanceDelta();
        long fromAvailable = Math.min(available, amount);
        long remaining = amount - fromAvailable;
        List<PointReservation> ordered = reservations.stream().filter(reservation -> reservation.state() == PointReservationState.HELD)
                .sorted(Comparator.comparing(PointReservation::reservedAt).reversed()
                        .thenComparing(reservation -> reservation.id().toString())).toList();
        for (PointReservation reservation : ordered) {
            long reduction = Math.min(remaining, reservation.protectedPrincipal());
            if (reduction != 0) {
                reservations.set(reservations.indexOf(reservation), reservation.reducePrincipal(reduction));
                remaining -= reduction;
            }
        }
        if (action.availablePrincipalDelta() != -fromAvailable || action.realizedDebtDelta() != remaining) {
            throw invalidLedger();
        }
    }

    private void verifyCompletion(List<PointReservation> reservations, PointLedgerDelta action, int actionIndex,
            PointValidityPeriod current, long available) {
        PointReservation previous = singleChangedReservation(reservations);
        PointReservation proposed = account.reservations().get(reservations.indexOf(previous));
        verifyEpoch(action, previous.epoch());
        if (previous.state() != PointReservationState.HELD || action.occurredAt().isBefore(previous.reservedAt())
                || action.reservedDelta() != -previous.amount()) {
            throw invalidLedger();
        }
        PointReservation expected;
        if (action.kind() == PointTransactionKind.CONSUME) {
            if (previous.orderId() == null || !previous.orderId().equals(proposed.orderId())) {
                throw invalidLedger();
            }
            expected = previous.complete(PointReservationState.CONSUMED, previous.orderId());
            long shortage = previous.amount() - previous.protectedPrincipal();
            long fromAvailable = Math.min(available, shortage);
            if (action.availablePrincipalDelta() != -fromAvailable || action.realizedDebtDelta() != shortage - fromAvailable) {
                throw invalidLedger();
            }
        } else {
            if (previous.orderId() != null && !previous.orderId().equals(proposed.orderId())) {
                throw invalidLedger();
            }
            expected = previous.complete(PointReservationState.RELEASED, proposed.orderId());
            verifyRelease(action, actionIndex, previous, current);
        }
        if (!expected.equals(proposed)) {
            throw invalidLedger();
        }
        reservations.set(reservations.indexOf(previous), expected);
    }

    private void verifyRelease(PointLedgerDelta action, int actionIndex, PointReservation previous,
            PointValidityPeriod current) {
        long principal = previous.protectedPrincipal();
        boolean openEpoch = current != null && current.closedAt() == null && current.epoch() == previous.epoch();
        if (openEpoch) {
            long debtOffset = Math.min(before.realizedDebt(), principal);
            if (actionIndex + 1 != ledger.size() || action.availablePrincipalDelta() != principal - debtOffset
                    || action.realizedDebtDelta() != -debtOffset) {
                throw invalidLedger();
            }
        } else {
            if (action.availablePrincipalDelta() != 0 || action.realizedDebtDelta() != 0
                    || !action.principalChanges().isEmpty() || actionIndex + (principal == 0 ? 1 : 2) != ledger.size()) {
                throw invalidLedger();
            }
            if (principal != 0) {
                PointLedgerDelta expiry = ledger.getLast();
                verifyEpoch(expiry, previous.epoch());
                if (expiry.balanceDelta() != -principal || expiry.availablePrincipalDelta() != 0
                        || expiry.principalChanges().size() != 1
                        || !expiry.principalChanges().getFirst().reservationId().equals(previous.id())) {
                    throw invalidLedger();
                }
            }
        }
    }

    private static void verifyCredit(PointLedgerDelta action, long debt) {
        long debtOffset = Math.min(debt, action.balanceDelta());
        if (action.availablePrincipalDelta() != action.balanceDelta() - debtOffset
                || action.realizedDebtDelta() != -debtOffset) {
            throw invalidLedger();
        }
    }

    private void verifyLedger() {
        if (!before.memberId().equals(account.memberId()) || account.version() < before.version()
                || (!before.equals(account) && account.version() == before.version())
                || (!ledger.isEmpty() && account.version() == before.version())) {
            throw invalidLedger();
        }
        Map<UUID, Long> principals = new HashMap<>();
        Map<UUID, Long> guarantees = new HashMap<>();
        before.reservations().forEach(reservation -> principals.put(reservation.id(), reservation.protectedPrincipal()));
        account.reservations().forEach(reservation -> guarantees.put(reservation.id(), reservation.amount()));
        if (!guarantees.keySet().containsAll(principals.keySet())) {
            throw invalidLedger();
        }
        long balance = before.balance();
        long reserved = before.reserved();
        long available = before.availablePrincipal();
        long debt = before.realizedDebt();
        for (int index = 0; index < ledger.size(); index++) {
            PointLedgerDelta entry = ledger.get(index);
            long principalDelta = applyPrincipalChanges(entry, principals, guarantees);
            verifyKind(entry, principalDelta);
            balance = PointAmounts.checked(Math.addExact(balance, entry.balanceDelta()));
            reserved = PointAmounts.checked(Math.addExact(reserved, entry.reservedDelta()));
            available = PointAmounts.checked(Math.addExact(available, entry.availablePrincipalDelta()));
            debt = PointAmounts.checked(Math.addExact(debt, entry.realizedDebtDelta()));
            if (balance != entry.resultingBalance() || reserved != entry.resultingReserved()
                    || reserved < 0 || available < 0 || debt < 0 || (available > 0 && debt > 0)) {
                throw invalidLedger();
            }
            long expected = Math.addExact(Math.subtractExact(entry.availablePrincipalDelta(),
                    entry.realizedDebtDelta()), principalDelta);
            if (entry.balanceDelta() != expected && !isClosedReturnPair(index)) {
                throw invalidLedger();
            }
        }
        if (balance != account.balance() || reserved != account.reserved()
                || available != account.availablePrincipal() || debt != account.realizedDebt()
                || account.reservations().stream().anyMatch(reservation ->
                    principals.getOrDefault(reservation.id(), 0L) != reservation.protectedPrincipal())) {
            throw invalidLedger();
        }
    }

    private static void verifyKind(PointLedgerDelta entry, long principalDelta) {
        long balance = entry.balanceDelta();
        long reserved = entry.reservedDelta();
        long available = entry.availablePrincipalDelta();
        long debt = entry.realizedDebtDelta();
        boolean principalNonIncreasing = entry.principalChanges().stream()
                .allMatch(change -> change.principalDelta() < 0);
        boolean valid = switch (entry.kind()) {
            case EARN, RETURN -> balance > 0 && reserved == 0 && available >= 0 && debt <= 0
                    && entry.principalChanges().isEmpty();
            case RESERVE -> balance == 0 && reserved > 0 && available == -reserved && debt == 0
                    && principalDelta == reserved && entry.principalChanges().size() == 1;
            case REVOKE -> balance < 0 && reserved == 0 && available <= 0 && debt >= 0 && principalNonIncreasing;
            case CONSUME -> balance < 0 && reserved == balance && available <= 0 && debt >= 0 && principalNonIncreasing;
            case RELEASE -> balance == 0 && reserved < 0 && available >= 0 && debt <= 0 && principalNonIncreasing;
            case EXPIRE -> balance <= 0 && reserved == 0 && available <= 0 && debt == 0 && principalNonIncreasing;
            case ADJUST -> reserved == 0 && (balance > 0 && available >= 0 && debt <= 0
                    && entry.principalChanges().isEmpty()
                    || balance < 0 && available <= 0 && debt >= 0 && principalNonIncreasing);
            case WITHDRAW_SETTLE -> reserved == 0 && available <= 0 && debt <= 0
                    && entry.resultingBalance() == 0 && entry.resultingReserved() == 0
                    && entry.principalChanges().isEmpty();
        };
        if (!valid) {
            throw invalidLedger();
        }
    }

    private static long applyPrincipalChanges(PointLedgerDelta entry, Map<UUID, Long> principals,
            Map<UUID, Long> guarantees) {
        Set<UUID> seen = new HashSet<>();
        long delta = 0;
        for (PointLedgerDelta.PrincipalChange change : entry.principalChanges()) {
            Long guarantee = guarantees.get(change.reservationId());
            if (guarantee == null || !seen.add(change.reservationId())) {
                throw invalidLedger();
            }
            long next = PointAmounts.checked(Math.addExact(principals.getOrDefault(change.reservationId(), 0L),
                    change.principalDelta()));
            if (next != change.resultingPrincipal() || next < 0 || next > guarantee) {
                throw invalidLedger();
            }
            principals.put(change.reservationId(), next);
            delta = Math.addExact(delta, change.principalDelta());
        }
        return delta;
    }

    private boolean isClosedReturnPair(int index) {
        PointLedgerDelta entry = ledger.get(index);
        if (entry.kind() == PointTransactionKind.RETURN && index + 1 < ledger.size()) {
            return isClosedReturn(entry, ledger.get(index + 1));
        }
        return entry.kind() == PointTransactionKind.EXPIRE && index > 0
                && isClosedReturn(ledger.get(index - 1), entry);
    }

    private boolean isClosedReturn(PointLedgerDelta returned, PointLedgerDelta expired) {
        if (returned.kind() != PointTransactionKind.RETURN || expired.kind() != PointTransactionKind.EXPIRE
                || returned.balanceDelta() <= 0 || expired.balanceDelta() != -returned.balanceDelta()
                || returned.epoch() == null || !Objects.equals(returned.epoch(), expired.epoch())
                || !returned.occurredAt().equals(expired.occurredAt()) || !hasNoPrincipalMovement(returned)
                || !hasNoPrincipalMovement(expired)) {
            return false;
        }
        return account.validityPeriods().stream().anyMatch(period -> period.epoch() == returned.epoch().longValue()
                && period.closedAt() != null && !returned.occurredAt().isBefore(period.closedAt()));
    }

    private static boolean hasNoPrincipalMovement(PointLedgerDelta entry) {
        return entry.availablePrincipalDelta() == 0 && entry.realizedDebtDelta() == 0 && entry.reservedDelta() == 0
                && entry.principalChanges().isEmpty();
    }

    private static IllegalArgumentException invalidLedger() {
        return new IllegalArgumentException("Point mutation ledger differs from account movement");
    }
}
