package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.validation.DomainValidator;
import com.netakiryosuke.point.domain.valueobject.PointAccountState;
import com.netakiryosuke.point.domain.valueobject.AdjustmentKind;
import com.netakiryosuke.point.domain.shared.PointAmounts;
import com.netakiryosuke.point.domain.valueobject.PointReservationState;
import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public record PointAccount(
        @NotNull
        UUID memberId,
        @Min(-PointAmounts.MAX)
        @Max(PointAmounts.MAX)
        long balance,
        @PositiveOrZero
        @Max(PointAmounts.MAX)
        long availablePrincipal,
        @PositiveOrZero
        @Max(PointAmounts.MAX)
        long realizedDebt,
        @PositiveOrZero
        @Max(PointAmounts.MAX)
        long reserved,
        @NotNull
        PointAccountState state,
        @PositiveOrZero
        @Max(PointAmounts.MAX)
        long version,
        @Positive
        @Max(PointAmounts.MAX)
        Long currentEpoch,
        @NotNull
        List<@NotNull @Valid PointValidityPeriod> validityPeriods,
        @NotNull
        List<@NotNull @Valid PointReservation> reservations) {

    public PointAccount(UUID memberId, long balance, long availablePrincipal, long realizedDebt, long reserved,
            PointAccountState state, long version, Long currentEpoch, List<PointValidityPeriod> validityPeriods,
            List<PointReservation> reservations) {
        this.memberId = memberId;
        this.balance = balance;
        this.availablePrincipal = availablePrincipal;
        this.realizedDebt = realizedDebt;
        this.reserved = reserved;
        this.state = state;
        this.version = version;
        this.currentEpoch = currentEpoch;
        this.validityPeriods = validityPeriods == null ? null : Collections.unmodifiableList(new ArrayList<>(validityPeriods));
        this.reservations = reservations == null ? null : Collections.unmodifiableList(new ArrayList<>(reservations));
        DomainValidator.validate(this);
        verifyState();
    }

    public static PointAccount empty(UUID memberId) {
        return new PointAccount(memberId, 0, 0, 0, 0, PointAccountState.ACTIVE, 0, null, List.of(), List.of());
    }

    /**
     * 期限世代の並びは維持し、予約の並びには依存せず口座の業務状態と更新版を比較する。
     * 予約ID等の一意性は集約の生成・復元時に保証されている。
     */
    public boolean hasSameSnapshotAs(PointAccount other) {
        return memberId.equals(other.memberId())
                && balance == other.balance()
                && reserved == other.reserved()
                && availablePrincipal == other.availablePrincipal()
                && realizedDebt == other.realizedDebt()
                && state == other.state()
                && version == other.version()
                && Objects.equals(currentEpoch, other.currentEpoch())
                && validityPeriods.equals(other.validityPeriods())
                && new HashSet<>(reservations).equals(new HashSet<>(other.reservations()));
    }

    /**
     * 生成・復元された口座が次の集約不変条件を満たすことを保証する。
     * <ul>
     *   <li>利用可能原資と確定債務は同時に正にならない。ACTIVE以外は予約額が0、CLOSEDは残高も0。</li>
     *   <li>期限世代が未設定なら期限履歴・予約は空、利用可能原資は0。
     *       世代番号は1から欠番・重複なく連続し、後続世代は前世代の閉鎖以降に開始する。
     *       現在世代は最新世代と一致し、正の利用可能原資は未閉鎖の現在世代にのみ属する。</li>
     *   <li>各予約は同一会員に属し、予約日時が紐づく期限世代の予約可能期間内にある。
     *       予約ID、予約キー、チェックアウトIDと試行IDの組は重複不可。
     *       RELEASED以外の予約に紐づく注文IDも重複不可。</li>
     *   <li>残高は利用可能原資と予約保護原資の合計から確定債務を引いた値、
     *       予約額はHELDの予約保証額の合計と一致する。</li>
     * </ul>
     *
     * @throws IllegalArgumentException 集約不変条件に違反する場合
     * @throws ArithmeticException 世代番号または金額の計算でオーバーフローする場合
     */
    private void verifyState() {
        if (availablePrincipal > 0 && realizedDebt > 0) {
            throw new IllegalArgumentException("Point principal and debt conflict");
        }
        if (state != PointAccountState.ACTIVE && reserved != 0
                || state == PointAccountState.CLOSED && balance != 0) {
            throw new IllegalArgumentException("Invalid account state");
        }
        if (currentEpoch == null && (!validityPeriods.isEmpty() || availablePrincipal != 0 || !reservations.isEmpty())) {
            throw new IllegalArgumentException("Missing point validity epoch");
        }
        Map<Long, PointValidityPeriod> epochs = new HashMap<>();
        PointValidityPeriod previous = null;
        for (PointValidityPeriod period : validityPeriods.stream()
                .sorted(Comparator.comparingLong(PointValidityPeriod::epoch)).toList()) {
            if (epochs.putIfAbsent(period.epoch(), period) != null || (previous == null && period.epoch() != 1)
                    || (previous != null && (period.epoch() != Math.incrementExact(previous.epoch())
                        || previous.closedAt() == null || period.openedAt().isBefore(previous.closedAt())))) {
                throw new IllegalArgumentException("Conflicting point validity periods");
            }
            previous = period;
        }
        if (currentEpoch != null && (previous == null || currentEpoch.longValue() != previous.epoch())) {
            throw new IllegalArgumentException("Invalid current point epoch");
        }
        if (availablePrincipal > 0 && (previous == null || previous.closedAt() != null)) {
            throw new IllegalArgumentException("Principal requires open validity period");
        }
        Set<UUID> reservationIds = new HashSet<>();
        Set<String> reservationKeys = new HashSet<>();
        Set<List<UUID>> attempts = new HashSet<>();
        Set<UUID> orders = new HashSet<>();
        for (PointReservation reservation : reservations) {
            PointValidityPeriod period = epochs.get(reservation.epoch());
            if (!memberId.equals(reservation.memberId()) || period == null || !period.containsReservation(reservation.reservedAt())
                    || !reservationIds.add(reservation.id()) || !reservationKeys.add(reservation.reservationKey())
                    || !attempts.add(List.of(reservation.checkoutId(), reservation.attemptId()))
                    || (reservation.orderId() != null && reservation.state() != PointReservationState.RELEASED
                        && !orders.add(reservation.orderId()))) {
                throw new IllegalArgumentException("Conflicting point reservation");
            }
        }
        if (balance != calculateBalance(availablePrincipal, realizedDebt, reservations)
                || reserved != calculateReserved(reservations)) {
            throw new IllegalArgumentException("Inconsistent point balance");
        }
    }

    private static long calculateBalance(long principal, long debt, List<PointReservation> reservations) {
        long protectedTotal = 0;
        for (PointReservation reservation : reservations) {
            protectedTotal = Math.addExact(protectedTotal, reservation.protectedPrincipal());
        }
        return PointAmounts.checked(Math.subtractExact(Math.addExact(principal, protectedTotal), debt));
    }

    private static long calculateReserved(List<PointReservation> reservations) {
        long result = 0;
        for (PointReservation reservation : reservations) {
            if (reservation.state() == PointReservationState.HELD) {
                result = Math.addExact(result, reservation.amount());
            }
        }
        return PointAmounts.checked(result);
    }

    private PointValidityPeriod currentPeriod() {
        if (currentEpoch == null) {
            return null;
        }
        return validityPeriods.stream().filter(period -> period.epoch() == currentEpoch.longValue())
                .findFirst().orElseThrow();
    }

    public long availableAt(Instant now, boolean memberCanRedeem) {
        if (!memberCanRedeem || state != PointAccountState.ACTIVE) {
            return 0;
        }
        PointValidityPeriod period = currentPeriod();
        long effectiveBalance = period != null && period.isExpiredAt(now) ? balance - availablePrincipal : balance;
        return Math.max(0, effectiveBalance - reserved);
    }

    public PointMutation expire(Instant now) {
        PointValidityPeriod period = currentPeriod();
        if (state == PointAccountState.CLOSED || period == null || period.closedAt() != null || !period.isExpiredAt(now)) {
            return new PointMutation(this, this, List.of());
        }
        PointAccount after = updated(0, realizedDebt, replacePeriod(period.close(now)), reservations, currentEpoch);
        return change(after, PointTransactionKind.EXPIRE, period.epoch(), now);
    }

    public PointMutation prepareClosure(Instant now) {
        requireActive();
        if (reserved != 0) {
            throw new IllegalStateException("Point account has held reservations");
        }
        PointMutation expiration = expireClosure(now);
        PointAccount before = expiration.account();
        PointAccount after = before.withClosureState(PointAccountState.PREPARED, before.availablePrincipal, before.realizedDebt);
        return append(expiration, new PointMutation(before, after, List.of()));
    }

    public PointMutation abortClosure(Instant now) {
        requirePrepared();
        PointMutation expiration = expireClosure(now);
        PointAccount before = expiration.account();
        PointAccount after = before.withClosureState(PointAccountState.ACTIVE, before.availablePrincipal, before.realizedDebt);
        return append(expiration, new PointMutation(before, after, List.of()));
    }

    public PointMutation commitClosure(Instant now) {
        requirePrepared();
        PointMutation expiration = expireClosure(now);
        PointAccount before = expiration.account();
        PointAccount after = before.withClosureState(PointAccountState.CLOSED, 0, 0);
        return append(expiration, before.change(after, PointTransactionKind.WITHDRAW_SETTLE, before.currentEpoch, now));
    }

    private PointMutation expireClosure(Instant now) {
        PointValidityPeriod period = currentPeriod();
        if (now == null || (period != null && (now.isBefore(period.openedAt())
                || PointValidityPeriod.businessDate(now).isBefore(period.lastEarnedOn())
                || (period.closedAt() != null && now.isBefore(period.closedAt()))))) {
            throw new IllegalArgumentException("Invalid point account closure time");
        }
        return expire(now);
    }

    private void requirePrepared() {
        if (state != PointAccountState.PREPARED) {
            throw new IllegalStateException("Point account closure is not prepared");
        }
    }

    private PointAccount withClosureState(PointAccountState nextState, long principal, long debt) {
        return new PointAccount(memberId, calculateBalance(principal, debt, reservations), principal, debt,
                reserved, nextState, Math.incrementExact(version), currentEpoch, validityPeriods, reservations);
    }

    public PointMutation earn(long points, Instant now) {
        requireActive();
        PointMutation expiration = expire(now);
        if (points == 0) {
            return expiration;
        }
        PointAmounts.positive(points);
        return append(expiration, expiration.account().creditEarned(points, now, null));
    }

    private PointMutation creditEarned(long points, Instant now, AdjustmentKind adjustmentKind) {
        long debtOffset = Math.min(realizedDebt, points);
        long debt = realizedDebt - debtOffset;
        long principal = PointAmounts.checked(Math.addExact(availablePrincipal, points - debtOffset));
        PointValidityPeriod period = currentPeriod();
        List<PointValidityPeriod> periods;
        long epoch;
        if (period == null || period.closedAt() != null) {
            epoch = period == null ? 1 : PointAmounts.checked(Math.incrementExact(period.epoch()));
            periods = new ArrayList<>(validityPeriods);
            periods.add(PointValidityPeriod.open(epoch, now));
        } else {
            epoch = period.epoch();
            periods = replacePeriod(period.extend(now));
        }
        PointAccount after = updated(principal, debt, periods, reservations, epoch);
        return adjustmentKind == null ? change(after, PointTransactionKind.EARN, epoch, now)
                : adjustment(after, adjustmentKind, now);
    }

    public PointMutation adjust(long delta, AdjustmentKind adjustmentKind, Instant now) {
        requireActive();
        if (adjustmentKind == null || now == null || delta == 0) {
            throw new IllegalArgumentException("Invalid point adjustment");
        }
        PointAmounts.checked(delta);
        if (adjustmentKind == AdjustmentKind.NEW_EARN) {
            PointAmounts.positive(delta);
            PointMutation expiration = expire(now);
            return append(expiration, expiration.account().creditEarned(delta, now, adjustmentKind));
        }
        PointValidityPeriod period = currentPeriod();
        if (period == null || period.closedAt() != null || period.isExpiredAt(now) || now.isBefore(period.openedAt())) {
            throw new IllegalStateException("Correction requires current valid epoch");
        }
        if (delta < 0) {
            return debit(-delta, now, adjustmentKind);
        }
        long debtOffset = Math.min(realizedDebt, delta);
        PointAccount after = updated(PointAmounts.checked(Math.addExact(availablePrincipal, delta - debtOffset)),
                realizedDebt - debtOffset, validityPeriods, reservations, currentEpoch);
        return adjustment(after, adjustmentKind, now);
    }

    private PointMutation adjustment(PointAccount after, AdjustmentKind adjustmentKind, Instant now) {
        return new PointMutation(this, after, List.of(delta(after, PointTransactionKind.ADJUST,
                after.currentEpoch, now, 0)), adjustmentKind);
    }

    public PointMutation reserve(UUID reservationId, String reservationKey, UUID checkoutId, UUID attemptId,
            long points, boolean memberCanRedeem, Instant now) {
        requireActive();
        PointAmounts.positive(points);
        if (reservationId == null || reservationId.version() != 7 || reservationId.variant() != 2) {
            throw new IllegalArgumentException("Invalid new reservation identifier");
        }
        PointMutation expiration = expire(now);
        PointAccount before = expiration.account();
        if (points > before.availableAt(now, memberCanRedeem)) {
            throw new IllegalStateException("Insufficient available points");
        }
        List<PointReservation> held = new ArrayList<>(before.reservations);
        held.add(new PointReservation(reservationId, memberId, reservationKey, checkoutId, attemptId, null,
                points, points, now, before.currentEpoch, PointReservationState.HELD, 0));
        PointAccount after = before.updated(before.availablePrincipal - points, before.realizedDebt,
                before.validityPeriods, held, before.currentEpoch);
        return append(expiration, before.change(after, PointTransactionKind.RESERVE, before.currentEpoch, now));
    }

    public PointMutation revoke(long points, Instant now) {
        requireActive();
        PointAmounts.positive(points);
        PointMutation expiration = expire(now);
        return append(expiration, expiration.account().debit(points, now, null));
    }

    private PointMutation debit(long points, Instant now, AdjustmentKind adjustmentKind) {
        long fromPrincipal = Math.min(availablePrincipal, points);
        long remaining = points - fromPrincipal;
        List<PointReservation> adjusted = new ArrayList<>(reservations);
        List<PointReservation> ordered = reservations.stream()
                .filter(reservation -> reservation.state() == PointReservationState.HELD)
                .sorted(Comparator.comparing(PointReservation::reservedAt).reversed()
                        .thenComparing(reservation -> reservation.id().toString())).toList();
        for (PointReservation reservation : ordered) {
            long reduction = Math.min(remaining, reservation.protectedPrincipal());
            if (reduction > 0) {
                adjusted.set(adjusted.indexOf(reservation), reservation.reducePrincipal(reduction));
                remaining -= reduction;
            }
        }
        PointAccount after = updated(availablePrincipal - fromPrincipal,
                PointAmounts.checked(Math.addExact(realizedDebt, remaining)), validityPeriods, adjusted, currentEpoch);
        return adjustmentKind == null ? change(after, PointTransactionKind.REVOKE, currentEpoch, now)
                : adjustment(after, adjustmentKind, now);
    }

    public PointMutation bindOrder(UUID reservationId, UUID orderId, UUID expectedMemberId, UUID checkoutId,
            long points, Instant now) {
        requireActive();
        PointReservation reservation = lookupReservation(reservationId);
        verifyOperationTime(reservation, now);
        if (!memberId.equals(expectedMemberId) || !reservation.checkoutId().equals(checkoutId)
                || reservation.amount() != points) {
            throw new IllegalArgumentException("Order acceptance differs from reservation");
        }
        PointReservation bound = reservation.bindOrder(orderId);
        if (bound == reservation) {
            return new PointMutation(this, this, List.of());
        }
        PointMutation expiration = expire(now);
        PointAccount before = expiration.account();
        PointAccount after = before.updated(before.availablePrincipal, before.realizedDebt, before.validityPeriods,
                before.replaceReservation(bound), before.currentEpoch);
        return append(expiration, new PointMutation(before, after, List.of()));
    }

    public PointMutation consume(UUID reservationId, UUID expectedOrderId, Instant now) {
        requireActive();
        PointMutation expiration = expire(now);
        PointAccount before = expiration.account();
        PointReservation reservation = before.lookupHeld(reservationId);
        verifyOperationTime(reservation, now);
        if (reservation.orderId() == null || !reservation.orderId().equals(expectedOrderId)) {
            throw new IllegalStateException("Reservation is not bound to the expected order");
        }
        long shortage = reservation.amount() - reservation.protectedPrincipal();
        long fromPrincipal = Math.min(before.availablePrincipal, shortage);
        long debt = PointAmounts.checked(Math.addExact(before.realizedDebt, shortage - fromPrincipal));
        PointAccount after = before.updated(before.availablePrincipal - fromPrincipal, debt, before.validityPeriods,
                before.replaceReservation(reservation.complete(PointReservationState.CONSUMED, expectedOrderId)), before.currentEpoch);
        return append(expiration, before.change(after, PointTransactionKind.CONSUME, reservation.epoch(), now));
    }

    public PointMutation releaseCompensation(UUID reservationId, Instant now) {
        requireActive();
        PointReservation reservation = lookupHeld(reservationId);
        if (reservation.orderId() != null) {
            throw new IllegalStateException("Bound reservation cannot be released as checkout compensation");
        }
        return releaseHeld(reservationId, null, now);
    }

    public PointMutation releaseOrder(UUID reservationId, UUID orderId, Instant now) {
        requireActive();
        if (orderId == null) {
            throw new IllegalArgumentException("Order cancellation requires order identifier");
        }
        PointReservation reservation = lookupHeld(reservationId);
        if (reservation.orderId() != null && !reservation.orderId().equals(orderId)) {
            throw new IllegalStateException("Reservation belongs to another order");
        }
        return releaseHeld(reservationId, orderId, now);
    }

    private PointMutation releaseHeld(UUID reservationId, UUID orderId, Instant now) {
        PointMutation expiration = expire(now);
        PointAccount before = expiration.account();
        PointReservation reservation = before.lookupHeld(reservationId);
        verifyOperationTime(reservation, now);
        long principal = reservation.protectedPrincipal();
        boolean current = before.isOpenEpoch(reservation.epoch());
        if (current) {
            long debtOffset = Math.min(before.realizedDebt, principal);
            PointAccount after = before.updated(PointAmounts.checked(Math.addExact(before.availablePrincipal,
                    principal - debtOffset)), before.realizedDebt - debtOffset, before.validityPeriods,
                    before.replaceReservation(reservation.complete(PointReservationState.RELEASED, orderId)), before.currentEpoch);
            return append(expiration, before.change(after, PointTransactionKind.RELEASE, reservation.epoch(), now));
        }
        PointAccount after = before.updated(before.availablePrincipal, before.realizedDebt, before.validityPeriods,
                before.replaceReservation(reservation.complete(PointReservationState.RELEASED, orderId)), before.currentEpoch);
        PointLedgerDelta release = new PointLedgerDelta(PointTransactionKind.RELEASE, 0, -reservation.amount(),
                0, 0, before.balance, after.reserved, reservation.epoch(), now, List.of());
        PointLedgerDelta expiry = principal == 0 ? null : before.delta(after, PointTransactionKind.EXPIRE,
                reservation.epoch(), now, 0);
        return append(expiration, new PointMutation(before, after, expiry == null ? List.of(release) : List.of(release, expiry)));
    }

    public PointMutation returnPoints(long points, long sourceEpoch, Instant now) {
        requireActive();
        PointAmounts.positive(points);
        PointMutation expiration = expire(now);
        PointAccount before = expiration.account();
        PointValidityPeriod sourcePeriod = before.validityPeriods.stream().filter(period -> period.epoch() == sourceEpoch)
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown point validity epoch"));
        if (now.isBefore(sourcePeriod.openedAt())) {
            throw new IllegalArgumentException("Return predates point validity period");
        }
        if (!before.isOpenEpoch(sourceEpoch)) {
            long returnedBalance = PointAmounts.checked(Math.addExact(before.balance, points));
            PointLedgerDelta returned = new PointLedgerDelta(PointTransactionKind.RETURN, points, 0, 0, 0,
                    returnedBalance, before.reserved, sourceEpoch, now, List.of());
            PointLedgerDelta expired = new PointLedgerDelta(PointTransactionKind.EXPIRE, -points, 0, 0, 0,
                    before.balance, before.reserved, sourceEpoch, now, List.of());
            PointAccount after = before.updated(before.availablePrincipal, before.realizedDebt, before.validityPeriods,
                    before.reservations, before.currentEpoch);
            return append(expiration, new PointMutation(before, after, List.of(returned, expired)));
        }
        long debtOffset = Math.min(before.realizedDebt, points);
        PointAccount after = before.updated(PointAmounts.checked(Math.addExact(before.availablePrincipal,
                points - debtOffset)), before.realizedDebt - debtOffset, before.validityPeriods,
                before.reservations, before.currentEpoch);
        return append(expiration, before.change(after, PointTransactionKind.RETURN, sourceEpoch, now));
    }

    private boolean isOpenEpoch(long epoch) {
        PointValidityPeriod period = currentPeriod();
        return period != null && period.closedAt() == null && period.epoch() == epoch;
    }

    private static void verifyOperationTime(PointReservation reservation, Instant now) {
        if (now.isBefore(reservation.reservedAt())) {
            throw new IllegalArgumentException("Operation predates point reservation");
        }
    }

    private PointReservation lookupReservation(UUID reservationId) {
        return reservations.stream().filter(candidate -> candidate.id().equals(reservationId)).findFirst().orElseThrow();
    }

    private PointReservation lookupHeld(UUID reservationId) {
        PointReservation reservation = lookupReservation(reservationId);
        reservation.requireHeld();
        return reservation;
    }

    private void requireActive() {
        if (state != PointAccountState.ACTIVE) {
            throw new IllegalStateException("Point account is not active");
        }
    }

    private List<PointValidityPeriod> replacePeriod(PointValidityPeriod replacement) {
        return validityPeriods.stream().map(period -> period.epoch() == replacement.epoch() ? replacement : period).toList();
    }

    private List<PointReservation> replaceReservation(PointReservation replacement) {
        return reservations.stream().map(reservation -> reservation.id().equals(replacement.id())
                ? replacement : reservation).toList();
    }

    private PointAccount updated(long principal, long debt, List<PointValidityPeriod> periods,
            List<PointReservation> nextReservations, Long epoch) {
        return new PointAccount(memberId, calculateBalance(principal, debt, nextReservations), principal, debt,
                calculateReserved(nextReservations), state, Math.incrementExact(version), epoch, periods, nextReservations);
    }

    private PointMutation change(PointAccount after, PointTransactionKind kind, Long epoch, Instant now) {
        return new PointMutation(this, after, List.of(delta(after, kind, epoch, now, after.reserved - reserved)));
    }

    private PointLedgerDelta delta(PointAccount after, PointTransactionKind kind, Long epoch, Instant now,
            long reservedDelta) {
        List<PointLedgerDelta.PrincipalChange> principalChanges = new ArrayList<>();
        for (PointReservation reservation : after.reservations) {
            long previous = reservations.stream().filter(candidate -> candidate.id().equals(reservation.id()))
                    .mapToLong(PointReservation::protectedPrincipal).findFirst().orElse(0);
            if (previous != reservation.protectedPrincipal()) {
                principalChanges.add(new PointLedgerDelta.PrincipalChange(reservation.id(),
                        reservation.protectedPrincipal() - previous, reservation.protectedPrincipal()));
            }
        }
        return new PointLedgerDelta(kind, after.balance - balance, reservedDelta,
                after.availablePrincipal - availablePrincipal, after.realizedDebt - realizedDebt,
                after.balance, after.reserved, epoch, now, principalChanges);
    }

    private static PointMutation append(PointMutation first, PointMutation second) {
        if (!first.account().equals(second.before())) {
            throw new IllegalArgumentException("Disconnected point mutations");
        }
        List<PointLedgerDelta> ledger = new ArrayList<>(first.ledger());
        ledger.addAll(second.ledger());
        return new PointMutation(first.before(), second.account(), ledger, second.adjustmentKind());
    }
}
