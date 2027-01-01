package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointLedgerDelta;
import com.netakiryosuke.point.domain.entity.PointMutation;
import com.netakiryosuke.point.domain.entity.PointReservation;
import com.netakiryosuke.point.domain.entity.PointValidityPeriod;
import com.netakiryosuke.point.domain.repository.PointAccountRepository;
import com.netakiryosuke.point.domain.valueobject.PointReservationState;
import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import jakarta.validation.ConstraintViolationException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcPointAccountRepository implements PointAccountRepository {
    private final JdbcClient jdbcClient;

    public JdbcPointAccountRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public Optional<PointAccount> findById(UUID memberId) {
        return jdbcClient.sql("""
                SELECT point_accounts.member_id,
                       point_accounts.balance, point_accounts.reserved,
                       point_accounts.available_principal, point_accounts.realized_debt,
                       point_accounts.state, point_accounts.version, point_accounts.current_epoch,
                       (SELECT COUNT(*) FROM point.point_operations
                        WHERE point_operations.account_member_id = :memberId AND point_operations.account_version_after IS NOT NULL) AS operation_count,
                       (SELECT COUNT(*) FROM point.point_validity_periods WHERE point_validity_periods.member_id = :memberId) AS period_count,
                       (SELECT COUNT(*) FROM point.point_reservations WHERE point_reservations.member_id = :memberId) AS reservation_count,
                       (SELECT COUNT(*) FROM point.point_reservation_principal_changes
                        INNER JOIN point.point_reservations
                            ON point_reservations.id = point_reservation_principal_changes.reservation_id
                        INNER JOIN point.point_transactions
                            ON point_transactions.id = point_reservation_principal_changes.transaction_id
                        WHERE point_reservations.member_id = :memberId
                            AND point_transactions.member_id <> :memberId) AS foreign_change_count,
                       point_transactions.id AS transaction_id,
                       point_transactions.operation_key, point_transactions.sequence,
                       point_transactions.kind AS transaction_kind,
                       point_transactions.balance_delta, point_transactions.reserved_delta,
                       point_transactions.available_principal_delta, point_transactions.realized_debt_delta,
                       point_transactions.resulting_balance, point_transactions.resulting_reserved,
                       point_transactions.epoch AS transaction_epoch, point_transactions.occurred_at,
                       point_operations.kind AS operation_kind,
                       point_operations.account_version_before, point_operations.account_version_after,
                       point_operations.completed_at,
                       point_validity_periods.epoch AS period_epoch,
                       point_validity_periods.last_earned_on, point_validity_periods.valid_through,
                       point_validity_periods.closed_at,
                       point_reservation_principal_changes.reservation_id AS changed_reservation_id,
                       point_reservation_principal_changes.principal_delta,
                       point_reservation_principal_changes.resulting_principal,
                       point_reservations.id AS reservation_id, point_reservations.member_id AS reservation_member_id,
                       point_reservations.reservation_key, point_reservations.checkout_id,
                       point_reservations.attempt_id, point_reservations.order_id,
                       point_reservations.amount, point_reservations.protected_principal,
                       point_reservations.reserved_at, point_reservations.epoch AS reservation_epoch,
                       point_reservations.state AS reservation_state, point_reservations.version AS reservation_version
                FROM point.point_accounts
                LEFT JOIN point.point_transactions ON point_transactions.member_id = point_accounts.member_id
                LEFT JOIN point.point_operations ON point_operations.operation_key = point_transactions.operation_key
                    AND point_operations.account_member_id = point_accounts.member_id
                LEFT JOIN point.point_validity_periods ON point_validity_periods.member_id = point_accounts.member_id
                    AND point_validity_periods.epoch = point_transactions.epoch
                LEFT JOIN point.point_reservation_principal_changes
                    ON point_reservation_principal_changes.transaction_id = point_transactions.id
                LEFT JOIN point.point_reservations
                    ON point_reservations.id = point_reservation_principal_changes.reservation_id
                WHERE point_accounts.member_id = :memberId
                ORDER BY point_operations.account_version_after, point_transactions.sequence,
                    point_transactions.id, point_reservation_principal_changes.reservation_id
                """)
                .param("memberId", memberId)
                .query((ResultSetExtractor<Optional<PointAccount>>) JdbcPointAccountRepository::mapAccount);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<PointAccount> findByIdForUpdate(UUID memberId) {
        List<UUID> locked = jdbcClient.sql("""
                SELECT member_id
                FROM point.point_accounts
                WHERE member_id = :memberId
                FOR UPDATE
                """)
                .param("memberId", memberId)
                .query(UUID.class)
                .list();
        return locked.isEmpty() ? Optional.empty() : findById(memberId);
    }

    private static Optional<PointAccount> mapAccount(ResultSet rows) throws SQLException {
        if (!rows.next()) {
            return Optional.empty();
        }
        UUID memberId = rows.getObject("member_id", UUID.class);
        long balance = rows.getLong("balance");
        long reserved = rows.getLong("reserved");
        long principal = rows.getLong("available_principal");
        long debt = rows.getLong("realized_debt");
        long version = rows.getLong("version");
        Long epoch = rows.getObject("current_epoch", Long.class);
        long operationCount = rows.getLong("operation_count");
        long periodCount = rows.getLong("period_count");
        long reservationCount = rows.getLong("reservation_count");
        if (!Objects.equals(rows.getString("state"), "ACTIVE") || rows.getLong("foreign_change_count") != 0) {
            throw unsupportedHistory();
        }

        Map<UUID, HistoryEntry> entries = new LinkedHashMap<>();
        Map<Long, PeriodState> periods = new LinkedHashMap<>();
        Map<UUID, PointReservation> reservations = new LinkedHashMap<>();
        try {
            do {
                UUID transactionId = rows.getObject("transaction_id", UUID.class);
                if (transactionId != null) {
                    HistoryEntry entry = entries.get(transactionId);
                    if (entry == null) {
                        entry = readHistoryEntry(rows);
                        entries.put(transactionId, entry);
                    }
                    Long periodEpoch = rows.getObject("period_epoch", Long.class);
                    if (periodEpoch != null) {
                        PeriodState period = new PeriodState(rows.getObject("last_earned_on", LocalDate.class),
                                rows.getObject("valid_through", LocalDate.class), instant(rows, "closed_at"));
                        periods.put(periodEpoch, period);
                    }
                    UUID changedReservationId = rows.getObject("changed_reservation_id", UUID.class);
                    if (changedReservationId != null) {
                        PointReservation reservation = readReservation(rows);
                        if (!memberId.equals(reservation.memberId()) || !changedReservationId.equals(reservation.id())
                                || reservation.state() != PointReservationState.HELD || reservation.orderId() != null) {
                            throw unsupportedHistory();
                        }
                        reservations.put(reservation.id(), reservation);
                        entry.changes().add(new PointLedgerDelta.PrincipalChange(changedReservationId,
                                rows.getLong("principal_delta"), rows.getLong("resulting_principal")));
                    }
                }
            } while (rows.next());

            PointAccount account = replay(memberId, entries, reservations, operationCount);
            if (account.balance() != balance || account.reserved() != reserved
                    || account.availablePrincipal() != principal || account.realizedDebt() != debt) {
                throw new IllegalStateException("Stored point totals differ from ledger");
            }
            if (account.version() != version || !Objects.equals(account.currentEpoch(), epoch)
                    || periods.size() != periodCount || periods.size() != account.validityPeriods().size()
                    || reservations.size() != reservationCount
                    || reservations.size() != account.reservations().size()
                    || account.reservations().stream().anyMatch(reservation -> !reservation.equals(reservations.get(reservation.id())))) {
                throw unsupportedHistory();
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

    private static PointAccount replay(UUID memberId, Map<UUID, HistoryEntry> entries,
            Map<UUID, PointReservation> reservations, long operationCount) {
        Map<String, List<HistoryEntry>> operations = new LinkedHashMap<>();
        for (HistoryEntry entry : entries.values()) {
            operations.computeIfAbsent(entry.operationKey(), key -> new ArrayList<>()).add(entry);
        }
        if (operations.size() != operationCount) {
            throw unsupportedHistory();
        }
        PointAccount current = PointAccount.empty(memberId);
        for (List<HistoryEntry> operation : operations.values()) {
            HistoryEntry first = operation.getFirst();
            HistoryEntry last = operation.getLast();
            if (first.versionBefore() == null || first.versionAfter() == null
                    || first.versionBefore().longValue() != current.version() || first.completedAt() == null
                    || operation.size() > 2 || first.delta().occurredAt().isAfter(first.completedAt())) {
                throw unsupportedHistory();
            }
            PointMutation mutation = switch (first.operationKind()) {
                case "OrderShipped" -> current.earn(last.delta().balanceDelta(), last.delta().occurredAt());
                case "ReturnRefunded" -> current.revoke(Math.negateExact(last.delta().balanceDelta()), last.delta().occurredAt());
                case "reserve" -> replayReservation(current, last, reservations);
                default -> throw unsupportedHistory();
            };
            PointTransactionKind expectedKind = switch (first.operationKind()) {
                case "OrderShipped" -> PointTransactionKind.EARN;
                case "ReturnRefunded" -> PointTransactionKind.REVOKE;
                case "reserve" -> PointTransactionKind.RESERVE;
                default -> throw unsupportedHistory();
            };
            if (last.delta().kind() != expectedKind || mutation.ledger().size() != operation.size()
                    || mutation.account().version() != first.versionAfter().longValue()) {
                throw unsupportedHistory();
            }
            for (int index = 0; index < operation.size(); index++) {
                HistoryEntry actual = operation.get(index);
                if (actual.sequence() != index + 1 || !Objects.equals(actual.versionBefore(), first.versionBefore())
                        || !Objects.equals(actual.versionAfter(), first.versionAfter())
                        || !Objects.equals(actual.operationKind(), first.operationKind())
                        || !Objects.equals(actual.completedAt(), first.completedAt())
                        || !normalized(mutation.ledger().get(index)).equals(actual.ledgerWithChanges())) {
                    throw unsupportedHistory();
                }
            }
            current = mutation.account();
        }
        return current;
    }

    private static PointMutation replayReservation(PointAccount current, HistoryEntry entry,
            Map<UUID, PointReservation> reservations) {
        if (entry.changes().size() != 1) {
            throw unsupportedHistory();
        }
        PointReservation reservation = reservations.get(entry.changes().getFirst().reservationId());
        if (reservation == null || current.reservations().stream().anyMatch(existing -> existing.id().equals(reservation.id()))) {
            throw unsupportedHistory();
        }
        return current.reserve(reservation.id(), reservation.reservationKey(), reservation.checkoutId(),
                reservation.attemptId(), reservation.amount(), true, entry.delta().occurredAt());
    }

    private static HistoryEntry readHistoryEntry(ResultSet rows) throws SQLException {
        Instant occurredAt = instant(rows, "occurred_at");
        PointLedgerDelta delta = new PointLedgerDelta(PointTransactionKind.valueOf(rows.getString("transaction_kind")),
                rows.getLong("balance_delta"), rows.getLong("reserved_delta"), rows.getLong("available_principal_delta"),
                rows.getLong("realized_debt_delta"), rows.getLong("resulting_balance"), rows.getLong("resulting_reserved"),
                rows.getObject("transaction_epoch", Long.class), occurredAt, List.of());
        return new HistoryEntry(rows.getString("operation_key"), rows.getInt("sequence"),
                rows.getString("operation_kind"), rows.getObject("account_version_before", Long.class),
                rows.getObject("account_version_after", Long.class), instant(rows, "completed_at"), delta, new ArrayList<>());
    }

    private static PointReservation readReservation(ResultSet rows) throws SQLException {
        return new PointReservation(rows.getObject("reservation_id", UUID.class),
                rows.getObject("reservation_member_id", UUID.class), rows.getString("reservation_key"),
                rows.getObject("checkout_id", UUID.class), rows.getObject("attempt_id", UUID.class),
                rows.getObject("order_id", UUID.class), rows.getLong("amount"), rows.getLong("protected_principal"),
                instant(rows, "reserved_at"), rows.getLong("reservation_epoch"),
                PointReservationState.valueOf(rows.getString("reservation_state")), rows.getLong("reservation_version"));
    }

    private static Instant instant(ResultSet rows, String column) throws SQLException {
        OffsetDateTime value = rows.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static PointLedgerDelta normalized(PointLedgerDelta delta) {
        return withChanges(delta, delta.principalChanges());
    }

    private static PointLedgerDelta withChanges(PointLedgerDelta delta, List<PointLedgerDelta.PrincipalChange> changes) {
        return new PointLedgerDelta(delta.kind(), delta.balanceDelta(), delta.reservedDelta(), delta.availablePrincipalDelta(),
                delta.realizedDebtDelta(), delta.resultingBalance(), delta.resultingReserved(), delta.epoch(), delta.occurredAt(),
                changes.stream().sorted(Comparator.comparing(PointLedgerDelta.PrincipalChange::reservationId)).toList());
    }

    private static IllegalStateException unsupportedHistory() {
        return new IllegalStateException("Stored point history is outside supported account movement");
    }

    private record PeriodState(LocalDate lastEarnedOn, LocalDate validThrough, Instant closedAt) {
    }

    private record HistoryEntry(String operationKey, int sequence, String operationKind, Long versionBefore,
            Long versionAfter, Instant completedAt, PointLedgerDelta delta, List<PointLedgerDelta.PrincipalChange> changes) {
        private PointLedgerDelta ledgerWithChanges() {
            return withChanges(delta, changes);
        }
    }
}
