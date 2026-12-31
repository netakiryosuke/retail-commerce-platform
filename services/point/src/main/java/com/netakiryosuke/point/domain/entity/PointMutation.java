package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.validation.DomainValidator;
import com.netakiryosuke.point.domain.shared.PointAmounts;
import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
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
        List<@NotNull @Valid PointLedgerDelta> ledger) {

    public PointMutation(PointAccount before, PointAccount account, List<PointLedgerDelta> ledger) {
        this.before = before;
        this.account = account;
        this.ledger = ledger == null ? null : Collections.unmodifiableList(new ArrayList<>(ledger));
        DomainValidator.validate(this);
        verifyOperationShape();
        verifyLedger();
    }

    @Override
    public String toString() {
        return "PointMutation[redacted]";
    }

    private void verifyOperationShape() {
        if (before.state() != account.state() || ledger.size() > 3) {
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
            case ADJUST, WITHDRAW_SETTLE -> false;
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
