package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import com.netakiryosuke.point.domain.valueobject.AdjustmentKind;
import com.netakiryosuke.point.domain.valueobject.PointReservationState;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PointMutationTest {
    private static final UUID MEMBER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID FIRST_ID = UUID.fromString("0195f8ab-1234-7000-8000-000000000001");
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant EXPIRED = Instant.parse("2028-01-01T15:00:00Z");

    @Test
    @DisplayName("閉鎖済み口座に期限失効差分を直接構築しても更新できず、準備中の通常失効はできる")
    void rejectsForgedExpiryAfterWithdrawal() {
        // Given
        PointAccount prepared = PointAccount.empty(MEMBER_ID).earn(100, NOW).account().prepareClosure(NOW).account();
        PointAccount closed = prepared.commitClosure(NOW).account();
        PointValidityPeriod period = closed.validityPeriods().getFirst();
        PointAccount fabricated = restored(closed, closed.version() + 1,
                List.of(period.close(EXPIRED)), closed.reservations());
        PointLedgerDelta zeroExpiry = new PointLedgerDelta(PointTransactionKind.EXPIRE, 0, 0, 0, 0,
                0, 0, closed.currentEpoch(), EXPIRED, List.of());

        // When
        Throwable forgedExpiry = Assertions.catchThrowable(() -> new PointMutation(closed, fabricated, List.of(zeroExpiry)));
        PointMutation closedExpiry = closed.expire(EXPIRED);
        PointMutation preparedExpiry = prepared.expire(EXPIRED);

        // Then
        Assertions.assertThat(forgedExpiry).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(closedExpiry.account()).isSameAs(closed);
        Assertions.assertThat(closedExpiry.ledger()).isEmpty();
        Assertions.assertThat(preparedExpiry.account().state()).isEqualTo(prepared.state());
        Assertions.assertThat(preparedExpiry.account().balance()).isZero();
        Assertions.assertThat(preparedExpiry.account().validityPeriods().getFirst().closedAt()).isEqualTo(EXPIRED);
        Assertions.assertThat(preparedExpiry.ledger()).extracting(PointLedgerDelta::kind)
                .containsExactly(PointTransactionKind.EXPIRE);
    }

    @Test
    @DisplayName("手動調整の由来欠落、非調整への偽装、期限由来の改変を拒否する")
    void rejectsForgedAdjustmentProvenance() {
        // Given
        PointAccount account = PointAccount.empty(MEMBER_ID).earn(100, NOW).account();
        Instant later = NOW.plusSeconds(86400);
        PointMutation earned = account.adjust(20, AdjustmentKind.NEW_EARN, later);
        PointMutation corrected = account.adjust(20, AdjustmentKind.CORRECTION, later);
        PointMutation debit = account.adjust(-20, AdjustmentKind.CORRECTION, later);
        PointMutation automatic = account.earn(20, later);

        // When・Then
        Assertions.assertThatThrownBy(() -> new PointMutation(account, earned.account(), earned.ledger()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointMutation(account, automatic.account(), automatic.ledger(), AdjustmentKind.NEW_EARN))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointMutation(account, earned.account(), earned.ledger(), AdjustmentKind.CORRECTION))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointMutation(account, corrected.account(), corrected.ledger(), AdjustmentKind.NEW_EARN))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointMutation(account, debit.account(), debit.ledger(), AdjustmentKind.NEW_EARN))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("追記された差分だけで残高・予約額・原資・負残債を再構成できる")
    void reconstructsLedger() {
        // Given
        PointMutation earned = PointAccount.empty(MEMBER_ID).earn(100, NOW);
        PointMutation held = earned.account().reserve(FIRST_ID, "first", UUID.randomUUID(), UUID.randomUUID(),
                80, true, NOW);
        PointMutation revoked = held.account().revoke(50, NOW);
        PointMutation nextEpoch = revoked.account().earn(40, EXPIRED);
        PointMutation released = nextEpoch.account().releaseCompensation(FIRST_ID, EXPIRED);

        // When
        List<PointLedgerDelta> ledger = List.of(earned, held, revoked, nextEpoch, released).stream()
                .flatMap(mutation -> mutation.ledger().stream()).toList();
        long balance = ledger.stream().mapToLong(PointLedgerDelta::balanceDelta).sum();
        long reserved = ledger.stream().mapToLong(PointLedgerDelta::reservedDelta).sum();
        long principal = ledger.stream().mapToLong(PointLedgerDelta::availablePrincipalDelta).sum();
        long debt = ledger.stream().mapToLong(PointLedgerDelta::realizedDebtDelta).sum();
        long protectedPrincipal = ledger.stream().flatMap(delta -> delta.principalChanges().stream())
                .mapToLong(PointLedgerDelta.PrincipalChange::principalDelta).sum();

        // Then
        Assertions.assertThat(balance).isEqualTo(released.account().balance());
        Assertions.assertThat(reserved).isEqualTo(released.account().reserved());
        Assertions.assertThat(principal).isEqualTo(released.account().availablePrincipal());
        Assertions.assertThat(debt).isEqualTo(released.account().realizedDebt());
        Assertions.assertThat(protectedPrincipal).isZero();
        Assertions.assertThat(balance).isEqualTo(40);
    }

    @Test
    @DisplayName("台帳の偽造差分・欠落・返還失効ペアの不完全記録を拒否する")
    void rejectsInconsistentMutationLedger() {
        // Given
        PointAccount empty = PointAccount.empty(MEMBER_ID);
        PointMutation earned = empty.earn(10, NOW);
        PointAccount expired = earned.account().expire(EXPIRED).account();
        PointMutation closedReturn = expired.returnPoints(5, 1, EXPIRED);
        PointMutation held = earned.account().reserve(FIRST_ID, "first", UUID.randomUUID(), UUID.randomUUID(),
                5, true, NOW);
        PointLedgerDelta invalidPrincipal = new PointLedgerDelta(PointTransactionKind.RESERVE, 0, 5, -5, 0,
                10, 5, 1L, NOW, List.of(new PointLedgerDelta.PrincipalChange(FIRST_ID, 4, 4)));
        PointLedgerDelta wrongKind = new PointLedgerDelta(PointTransactionKind.REVOKE, 10, 0, 10, 0,
                10, 0, 1L, NOW, List.of());
        PointLedgerDelta fabricatedRevocation = new PointLedgerDelta(PointTransactionKind.REVOKE, -5, 0, -5, 0,
                5, 0, 1L, NOW, List.of());
        PointLedgerDelta fabricatedEarn = new PointLedgerDelta(PointTransactionKind.EARN, 5, 0, 5, 0,
                10, 0, 1L, NOW, List.of());

        // When・Then
        Assertions.assertThatThrownBy(() -> new PointMutation(empty, earned.account(), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointMutation(empty, earned.account(), List.of(wrongKind)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointMutation(empty, earned.account(),
                List.of(earned.ledger().getFirst(), fabricatedRevocation, fabricatedEarn)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointMutation(earned.account(), held.account(), List.of(invalidPrincipal)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointMutation(expired, closedReturn.account(),
                List.of(closedReturn.ledger().getFirst()))).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(new PointMutation(expired, closedReturn.account(), closedReturn.ledger()).account())
                .isSameAs(closedReturn.account());
    }

    @Test
    @DisplayName("台帳のない操作は同一状態または未固定予約一件の注文固定に限定する")
    void rejectsForgedBindingAndVersion() {
        // Given
        PointAccount held = PointAccount.empty(MEMBER_ID).earn(100, NOW).account()
                .reserve(FIRST_ID, "first", UUID.randomUUID(), UUID.randomUUID(), 20, true, NOW).account();
        PointReservation reservation = held.reservations().getFirst();
        UUID orderId = UUID.randomUUID();
        PointMutation binding = held.bindOrder(FIRST_ID, orderId, MEMBER_ID, reservation.checkoutId(), 20, NOW);
        PointAccount bound = binding.account();
        PointReservation first = bound.reservations().getFirst();
        PointReservation rebind = new PointReservation(first.id(), first.memberId(), first.reservationKey(),
                first.checkoutId(), first.attemptId(), UUID.randomUUID(), first.amount(), first.protectedPrincipal(),
                first.reservedAt(), first.epoch(), first.state(), first.version() + 1);
        PointAccount fabricated = restored(bound, bound.version() + 1, bound.validityPeriods(), List.of(rebind));
        PointAccount wrongVersion = restored(bound, held.version() + 2, bound.validityPeriods(), bound.reservations());

        // When・Then
        Assertions.assertThat(new PointMutation(held, bound, List.of()).account()).isSameAs(bound);
        Assertions.assertThatThrownBy(() -> new PointMutation(bound, fabricated, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointMutation(held, wrongVersion, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("正しい金額差分でも予約識別値の改変や終端予約の復活を拒否する")
    void rejectsReservationMetadataRewrite() {
        // Given
        PointAccount held = PointAccount.empty(MEMBER_ID).earn(100, NOW).account()
                .reserve(FIRST_ID, "first", UUID.randomUUID(), UUID.randomUUID(), 80, true, NOW).account();
        PointMutation revoked = held.revoke(50, NOW);
        PointAccount honest = revoked.account();
        PointReservation reservation = honest.reservations().getFirst();
        PointReservation altered = new PointReservation(reservation.id(), reservation.memberId(), "tampered",
                reservation.checkoutId(), reservation.attemptId(), reservation.orderId(), reservation.amount(),
                reservation.protectedPrincipal(), reservation.reservedAt(), reservation.epoch(), reservation.state(),
                reservation.version());
        PointAccount rewritten = restored(honest, honest.version(), honest.validityPeriods(), List.of(altered));
        PointAccount released = held.releaseCompensation(FIRST_ID, NOW).account();
        PointReservation terminal = released.reservations().getFirst();
        PointReservation revived = new PointReservation(terminal.id(), terminal.memberId(), terminal.reservationKey(),
                terminal.checkoutId(), terminal.attemptId(), null, terminal.amount(), terminal.amount(), terminal.reservedAt(),
                terminal.epoch(), PointReservationState.HELD, terminal.version() + 1);
        PointAccount reopened = new PointAccount(MEMBER_ID, 100, 20, 0, 80, released.state(),
                released.version() + 1, 1L, released.validityPeriods(), List.of(revived));
        PointLedgerDelta forgedReserve = new PointLedgerDelta(PointTransactionKind.RESERVE, 0, 80, -80, 0,
                100, 80, 1L, NOW, List.of(new PointLedgerDelta.PrincipalChange(FIRST_ID, 80, 80)));

        // When・Then
        Assertions.assertThatThrownBy(() -> new PointMutation(held, rewritten, revoked.ledger()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointMutation(released, reopened, List.of(forgedReserve)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("台帳の有無にかかわらず期限世代の開設・閉鎖履歴を改変できない")
    void rejectsValidityHistoryRewrite() {
        // Given
        PointAccount initial = PointAccount.empty(MEMBER_ID).earn(100, NOW).account();
        PointValidityPeriod period = initial.validityPeriods().getFirst();
        PointValidityPeriod changedOpen = new PointValidityPeriod(period.epoch(), NOW.minusSeconds(1),
                period.lastEarnedOn(), period.validThrough(), null);
        PointAccount rewritten = restored(initial, initial.version() + 1, List.of(changedOpen), initial.reservations());
        PointMutation expiry = initial.expire(EXPIRED);
        PointAccount expired = expiry.account();
        PointValidityPeriod closed = expired.validityPeriods().getFirst();
        PointValidityPeriod wrongClose = new PointValidityPeriod(closed.epoch(), closed.openedAt(), closed.lastEarnedOn(),
                closed.validThrough(), EXPIRED.plusSeconds(1));
        PointAccount closedRewrite = restored(expired, expired.version(), List.of(wrongClose), expired.reservations());

        // When・Then
        Assertions.assertThatThrownBy(() -> new PointMutation(initial, rewritten, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointMutation(initial, closedRewrite, expiry.ledger()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(new PointMutation(initial, expired, expiry.ledger()).account()).isSameAs(expired);
    }

    private static PointAccount restored(PointAccount account, long version, List<PointValidityPeriod> periods,
            List<PointReservation> reservations) {
        return new PointAccount(account.memberId(), account.balance(), account.availablePrincipal(), account.realizedDebt(),
                account.reserved(), account.state(), version, account.currentEpoch(), periods, reservations);
    }
}
