package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointLedgerDelta;
import com.netakiryosuke.point.domain.entity.PointMutation;
import com.netakiryosuke.point.domain.entity.PointReservation;
import com.netakiryosuke.point.domain.entity.PointValidityPeriod;
import com.netakiryosuke.point.domain.repository.PointAccountRepository;
import com.netakiryosuke.point.domain.valueobject.AdjustmentKind;
import com.netakiryosuke.point.domain.valueobject.PointAccountState;
import com.netakiryosuke.point.domain.valueobject.PointReservationState;
import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import com.netakiryosuke.point.infrastructure.dao.PointAccountDao;
import com.netakiryosuke.point.infrastructure.dto.PointAccountHistoryRow;
import com.netakiryosuke.point.infrastructure.dto.PointAccountRow;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcPointAccountRepository implements PointAccountRepository {
    private static final String UNSUPPORTED_HISTORY = "Stored point history is outside supported account movement";
    private final PointAccountDao pointAccountDao;

    public JdbcPointAccountRepository(PointAccountDao pointAccountDao) {
        this.pointAccountDao = pointAccountDao;
    }

    @Override
    public Optional<PointAccount> findById(UUID memberId) {
        List<PointAccountRow> rows = pointAccountDao.selectById(memberId);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        PointAccountRow accountRow = rows.getFirst();
        if (!Objects.equals(accountRow.state(), "ACTIVE") || accountRow.unsupportedMovement()) {
            throw new IllegalStateException(UNSUPPORTED_HISTORY);
        }

        List<PointValidityPeriod> periods = new ArrayList<>();
        List<PointReservation> reservations = new ArrayList<>();
        try {
            for (PointAccountRow row : rows) {
                if (row.periodEpoch() != null) {
                    Instant openedAt = row.openedAt() == null ? null : row.openedAt().toInstant();
                    Instant firstEarnedAt = row.firstEarnedAt() == null ? null : row.firstEarnedAt().toInstant();
                    Instant firstEarnCompletedAt = row.firstEarnCompletedAt() == null ? null : row.firstEarnCompletedAt().toInstant();
                    if (openedAt == null || !openedAt.equals(firstEarnedAt)
                            || row.firstEarnedPoints() == null || row.firstEarnedPoints().longValue() <= 0
                            || !(Objects.equals(row.firstEarnOperationKind(), "OrderShipped")
                                || Objects.equals(row.firstEarnOperationKind(), "adjust"))
                            || row.firstEarnVersion() == null || row.firstEarnVersion().longValue() > accountRow.version()
                            || firstEarnCompletedAt == null || openedAt.isAfter(firstEarnCompletedAt)) {
                        throw new IllegalStateException("Stored validity period differs from its history");
                    }
                    periods.add(new PointValidityPeriod(row.periodEpoch(), openedAt, row.lastEarnedOn(),
                            row.validThrough(), row.closedAt() == null ? null : row.closedAt().toInstant()));
                }
                if (row.reservationId() != null) {
                    if (row.amount() == null || row.protectedPrincipal() == null
                            || row.reservationEpoch() == null || row.reservationVersion() == null
                            || row.reservationState() == null) {
                        throw new IllegalStateException("Stored point account is invalid");
                    }
                    PointReservation reservation = new PointReservation(
                            row.reservationId(),
                            row.reservationMemberId(),
                            row.reservationKey(),
                            row.checkoutId(),
                            row.attemptId(),
                            row.orderId(),
                            row.amount(),
                            row.protectedPrincipal(),
                            row.reservedAt() == null ? null : row.reservedAt().toInstant(),
                            row.reservationEpoch(),
                            PointReservationState.valueOf(row.reservationState()),
                            row.reservationVersion());
                    if (reservation.state() == PointReservationState.CONSUMED) {
                        throw new IllegalStateException(UNSUPPORTED_HISTORY);
                    }
                    reservations.add(reservation);
                }
            }
            return Optional.of(new PointAccount(accountRow.memberId(), accountRow.balance(),
                    accountRow.availablePrincipal(), accountRow.realizedDebt(), accountRow.reserved(),
                    PointAccountState.ACTIVE, accountRow.version(), accountRow.currentEpoch(), periods, reservations));
        } catch (IllegalArgumentException | ConstraintViolationException | ArithmeticException exception) {
            throw new IllegalStateException("Stored point account is invalid", exception);
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<PointAccount> findByIdForUpdate(UUID memberId) {
        if (pointAccountDao.lockById(memberId).isEmpty()) {
            return Optional.empty();
        }
        List<PointAccountHistoryRow> rows = pointAccountDao.selectHistoryById(memberId);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        PointAccountHistoryRow accountRow = rows.getFirst();
        if (!Objects.equals(accountRow.state(), "ACTIVE") || accountRow.foreignChangeCount() != 0) {
            throw new IllegalStateException(UNSUPPORTED_HISTORY);
        }

        Map<String, HistoryOperation> operations = new LinkedHashMap<>();
        Map<Long, PeriodState> periods = new LinkedHashMap<>();
        Map<UUID, PointReservation> reservations = new LinkedHashMap<>();
        try {
            for (PointAccountHistoryRow row : rows) {
                UUID transactionId = row.transactionId();
                if (row.operationKey() == null) {
                    if (transactionId != null) {
                        throw new IllegalStateException(UNSUPPORTED_HISTORY);
                    }
                    continue;
                }
                HistoryOperation operation = operations.computeIfAbsent(row.operationKey(), key -> new HistoryOperation(
                        row.operationKind(), row.accountVersionBefore(), row.accountVersionAfter(),
                        row.completedAt() == null ? null : row.completedAt().toInstant(),
                        row.operationOccurredAt() == null ? null : row.operationOccurredAt().toInstant(),
                        row.targetReservationId(), row.operationOrderId(), row.orderSequence(), row.releaseMode(), row.targetOrderId(), row.adjustmentKind(), row.resultRef(), new LinkedHashMap<>()));
                if (transactionId != null) {
                    HistoryEntry entry = operation.entries().get(transactionId);
                    if (entry == null) {
                        if (row.sequence() == null || row.transactionKind() == null || row.balanceDelta() == null
                                || row.reservedDelta() == null || row.availablePrincipalDelta() == null
                                || row.realizedDebtDelta() == null || row.resultingBalance() == null
                                || row.resultingReserved() == null) {
                            throw new IllegalStateException("Stored point account is invalid");
                        }
                        PointLedgerDelta delta = new PointLedgerDelta(
                                PointTransactionKind.valueOf(row.transactionKind()),
                                row.balanceDelta(),
                                row.reservedDelta(),
                                row.availablePrincipalDelta(),
                                row.realizedDebtDelta(),
                                row.resultingBalance(),
                                row.resultingReserved(),
                                row.transactionEpoch(),
                                row.occurredAt() == null ? null : row.occurredAt().toInstant(),
                                List.of());
                        entry = new HistoryEntry(
                                row.sequence(),
                                transactionId, row.actorRef(), row.reason(),
                                delta,
                                new ArrayList<>());
                        operation.entries().put(transactionId, entry);
                    }
                    if (row.periodEpoch() != null) {
                        periods.put(row.periodEpoch(), new PeriodState(row.lastEarnedOn(), row.validThrough(),
                                row.closedAt() == null ? null : row.closedAt().toInstant()));
                    }
                    UUID changedReservationId = row.changedReservationId();
                    if (changedReservationId != null) {
                        if (row.reservationId() == null || row.amount() == null || row.protectedPrincipal() == null
                                || row.reservationEpoch() == null || row.reservationVersion() == null
                                || row.reservationState() == null || row.principalDelta() == null
                                || row.resultingPrincipal() == null) {
                            throw new IllegalStateException("Stored point account is invalid");
                        }
                        PointReservation reservation = new PointReservation(
                                row.reservationId(),
                                row.reservationMemberId(),
                                row.reservationKey(),
                                row.checkoutId(),
                                row.attemptId(),
                                row.orderId(),
                                row.amount(),
                                row.protectedPrincipal(),
                                row.reservedAt() == null ? null : row.reservedAt().toInstant(),
                                row.reservationEpoch(),
                                PointReservationState.valueOf(row.reservationState()),
                                row.reservationVersion());
                        if (!accountRow.memberId().equals(reservation.memberId()) || !changedReservationId.equals(reservation.id())
                                || reservation.state() == PointReservationState.CONSUMED) {
                            throw new IllegalStateException(UNSUPPORTED_HISTORY);
                        }
                        reservations.put(reservation.id(), reservation);
                        entry.changes().add(new PointLedgerDelta.PrincipalChange(changedReservationId,
                                row.principalDelta(), row.resultingPrincipal()));
                    }
                }
            }

            PointAccount account = replay(accountRow.memberId(), operations, reservations, accountRow.operationCount());
            if (account.balance() != accountRow.balance() || account.reserved() != accountRow.reserved()
                    || account.availablePrincipal() != accountRow.availablePrincipal() || account.realizedDebt() != accountRow.realizedDebt()) {
                throw new IllegalStateException("Stored point totals differ from ledger");
            }
            if (account.version() != accountRow.version() || !Objects.equals(account.currentEpoch(), accountRow.currentEpoch())
                    || periods.size() != accountRow.periodCount() || periods.size() != account.validityPeriods().size()
                    || reservations.size() != accountRow.reservationCount()
                    || reservations.size() != account.reservations().size()
                    || account.reservations().stream().anyMatch(reservation -> !reservation.equals(reservations.get(reservation.id())))) {
                throw new IllegalStateException(UNSUPPORTED_HISTORY);
            }
            for (PointValidityPeriod period : account.validityPeriods()) {
                PeriodState actual = periods.get(period.epoch());
                if (actual == null || !Objects.equals(actual.lastEarnedOn(), period.lastEarnedOn())
                        || !Objects.equals(actual.validThrough(), period.validThrough())
                        || !Objects.equals(actual.closedAt(), period.closedAt())) {
                    throw new IllegalStateException("Stored validity period differs from its history");
                }
            }
            return Optional.of(account);
        } catch (IllegalArgumentException | ConstraintViolationException | ArithmeticException exception) {
            throw new IllegalStateException("Stored point account is invalid", exception);
        }
    }

    private static PointAccount replay(UUID memberId, Map<String, HistoryOperation> operations,
            Map<UUID, PointReservation> reservations, long operationCount) {
        if (operations.size() != operationCount) {
            throw new IllegalStateException(UNSUPPORTED_HISTORY);
        }
        PointAccount current = PointAccount.empty(memberId);
        for (HistoryOperation operation : operations.values()) {
            List<HistoryEntry> entries = new ArrayList<>(operation.entries().values());
            if (operation.versionBefore() == null || operation.versionAfter() == null
                    || operation.versionBefore().longValue() != current.version() || operation.completedAt() == null
                    || operation.occurredAt() == null || operation.occurredAt().isAfter(operation.completedAt())
                    || entries.size() > 3
                    || Objects.equals(operation.kind(), "adjust") != (operation.adjustmentKind() != null)) {
                throw new IllegalStateException(UNSUPPORTED_HISTORY);
            }
            PointMutation mutation;
            if (Objects.equals(operation.kind(), "OrderAccepted")) {
                mutation = replayBinding(current, operation);
            } else if (Objects.equals(operation.kind(), "release") || Objects.equals(operation.kind(), "OrderCancelled")) {
                mutation = replayRelease(current, operation);
            } else {
                if (entries.isEmpty()) {
                    throw new IllegalStateException(UNSUPPORTED_HISTORY);
                }
                HistoryEntry last = entries.getLast();
                PointTransactionKind expectedKind = switch (operation.kind()) {
                    case "OrderShipped" -> PointTransactionKind.EARN;
                    case "ReturnRefunded" -> PointTransactionKind.REVOKE;
                    case "reserve" -> PointTransactionKind.RESERVE;
                    case "adjust" -> PointTransactionKind.ADJUST;
                    default -> throw new IllegalStateException(UNSUPPORTED_HISTORY);
                };
                if (last.delta().kind() != expectedKind
                        || (expectedKind != PointTransactionKind.RESERVE && operation.targetReservationId() != null)) {
                    throw new IllegalStateException(UNSUPPORTED_HISTORY);
                }
                mutation = switch (operation.kind()) {
                    case "OrderShipped" -> current.earn(last.delta().balanceDelta(), operation.occurredAt());
                    case "ReturnRefunded" -> current.revoke(Math.negateExact(last.delta().balanceDelta()), operation.occurredAt());
                    case "reserve" -> replayReservation(current, last, operation, reservations);
                    case "adjust" -> replayAdjustment(current, last, operation, entries);
                    default -> throw new IllegalStateException(UNSUPPORTED_HISTORY);
                };
            }
            if (mutation.ledger().size() != entries.size() || mutation.account().version() != operation.versionAfter().longValue()) {
                throw new IllegalStateException(UNSUPPORTED_HISTORY);
            }
            for (int index = 0; index < entries.size(); index++) {
                HistoryEntry actual = entries.get(index);
                if (actual.sequence() != index + 1 || !operation.occurredAt().equals(actual.delta().occurredAt())
                        || !withChanges(mutation.ledger().get(index), mutation.ledger().get(index).principalChanges())
                            .equals(withChanges(actual.delta(), actual.changes()))) {
                    throw new IllegalStateException(UNSUPPORTED_HISTORY);
                }
            }
            current = mutation.account();
        }
        return current;
    }

    private static PointMutation replayAdjustment(PointAccount current, HistoryEntry last, HistoryOperation operation,
            List<HistoryEntry> entries) {
        if (operation.orderId() != null || operation.orderSequence() != null
                || operation.releaseMode() != null || operation.targetOrderId() != null
                || !Objects.equals(operation.resultRef(), last.id().toString())
                || entries.stream().anyMatch(entry -> entry.id().version() != 7 || entry.id().variant() != 2
                    || !Objects.equals(entry.actorRef(), last.actorRef()) || !Objects.equals(entry.reason(), last.reason()))) {
            throw new IllegalStateException(UNSUPPORTED_HISTORY);
        }
        return current.adjust(last.delta().balanceDelta(), AdjustmentKind.valueOf(operation.adjustmentKind()), operation.occurredAt());
    }

    private static PointMutation replayRelease(PointAccount current, HistoryOperation operation) {
        if (operation.targetReservationId() == null) {
            throw new IllegalStateException(UNSUPPORTED_HISTORY);
        }
        if (Objects.equals(operation.kind(), "OrderCancelled") && operation.orderId() != null
                && operation.orderSequence() != null && operation.releaseMode() == null && operation.targetOrderId() == null) {
            return current.releaseOrder(operation.targetReservationId(), operation.orderId(), operation.occurredAt());
        }
        if (!Objects.equals(operation.kind(), "release") || operation.orderId() != null || operation.orderSequence() != null) {
            throw new IllegalStateException(UNSUPPORTED_HISTORY);
        }
        if (Objects.equals(operation.releaseMode(), "CHECKOUT_COMPENSATION") && operation.targetOrderId() == null) {
            return current.releaseCompensation(operation.targetReservationId(), operation.occurredAt());
        }
        if (Objects.equals(operation.releaseMode(), "ORDER_CANCELLED") && operation.targetOrderId() != null) {
            return current.releaseOrder(operation.targetReservationId(), operation.targetOrderId(), operation.occurredAt());
        }
        throw new IllegalStateException(UNSUPPORTED_HISTORY);
    }

    private static PointMutation replayBinding(PointAccount current, HistoryOperation operation) {
        PointReservation target = current.reservations().stream()
                .filter(reservation -> reservation.id().equals(operation.targetReservationId()))
                .findFirst().orElseThrow(() -> new IllegalStateException(UNSUPPORTED_HISTORY));
        if (target.orderId() != null || operation.orderId() == null || !Long.valueOf(1).equals(operation.orderSequence())) {
            throw new IllegalStateException(UNSUPPORTED_HISTORY);
        }
        return current.bindOrder(target.id(), operation.orderId(), target.memberId(), target.checkoutId(),
                target.amount(), operation.occurredAt());
    }

    private static PointMutation replayReservation(PointAccount current, HistoryEntry entry,
            HistoryOperation operation, Map<UUID, PointReservation> reservations) {
        if (entry.changes().size() != 1 || !Objects.equals(operation.targetReservationId(), entry.changes().getFirst().reservationId())) {
            throw new IllegalStateException(UNSUPPORTED_HISTORY);
        }
        PointReservation reservation = reservations.get(entry.changes().getFirst().reservationId());
        if (reservation == null || current.reservations().stream().anyMatch(existing -> existing.id().equals(reservation.id()))) {
            throw new IllegalStateException(UNSUPPORTED_HISTORY);
        }
        return current.reserve(reservation.id(), reservation.reservationKey(), reservation.checkoutId(),
                reservation.attemptId(), reservation.amount(), true, operation.occurredAt());
    }

    private static PointLedgerDelta withChanges(PointLedgerDelta delta, List<PointLedgerDelta.PrincipalChange> changes) {
        return new PointLedgerDelta(delta.kind(), delta.balanceDelta(), delta.reservedDelta(), delta.availablePrincipalDelta(),
                delta.realizedDebtDelta(), delta.resultingBalance(), delta.resultingReserved(), delta.epoch(), delta.occurredAt(),
                changes.stream().sorted(Comparator.comparing(PointLedgerDelta.PrincipalChange::reservationId)).toList());
    }

    private record PeriodState(LocalDate lastEarnedOn, LocalDate validThrough, Instant closedAt) {
    }

    private record HistoryOperation(String kind, Long versionBefore, Long versionAfter, Instant completedAt,
            Instant occurredAt, UUID targetReservationId, UUID orderId, Long orderSequence,
            String releaseMode, UUID targetOrderId, String adjustmentKind, String resultRef, Map<UUID, HistoryEntry> entries) {
    }

    private record HistoryEntry(int sequence, UUID id, String actorRef, String reason, PointLedgerDelta delta, List<PointLedgerDelta.PrincipalChange> changes) {
    }
}
