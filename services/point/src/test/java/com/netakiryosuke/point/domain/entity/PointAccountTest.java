package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.valueobject.PointAccountState;
import com.netakiryosuke.point.domain.valueobject.AdjustmentKind;
import com.netakiryosuke.point.domain.shared.PointAmounts;
import com.netakiryosuke.point.domain.valueobject.PointReservationState;
import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PointAccountTest {
    private static final UUID MEMBER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID FIRST_ID = UUID.fromString("0195f8ab-1234-7000-8000-000000000001");
    private static final UUID ORDER_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final UUID OTHER_ORDER_ID = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final UUID SECOND_ID = UUID.fromString("0195f8ab-1234-7000-8000-000000000002");
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant EXPIRED = Instant.parse("2028-01-01T15:00:00Z");

    @Test
    @DisplayName("退会準備は残高を保ったまま利用を停止し、取消で同一口座の利用が戻る")
    void preparesAndAbortsClosure() {
        // Given
        PointAccount account = PointAccount.empty(MEMBER_ID).earn(100, NOW).account();

        // When
        PointMutation prepared = account.prepareClosure(NOW);
        PointMutation aborted = prepared.account().abortClosure(NOW.plusSeconds(1));

        // Then
        Assertions.assertThat(prepared.account().state()).isEqualTo(PointAccountState.PREPARED);
        Assertions.assertThat(prepared.account().balance()).isEqualTo(100);
        Assertions.assertThat(prepared.account().availableAt(NOW, true)).isZero();
        Assertions.assertThat(prepared.account().version()).isEqualTo(account.version() + 1);
        Assertions.assertThat(prepared.ledger()).isEmpty();
        Assertions.assertThatThrownBy(() -> prepared.account().earn(1, NOW)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> prepared.account().reserve(FIRST_ID, "key", UUID.randomUUID(),
                UUID.randomUUID(), 1, true, NOW)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(aborted.account().state()).isEqualTo(PointAccountState.ACTIVE);
        Assertions.assertThat(aborted.account().availableAt(NOW.plusSeconds(1), true)).isEqualTo(100);
        Assertions.assertThat(aborted.account().validityPeriods()).isEqualTo(account.validityPeriods());
        Assertions.assertThat(aborted.ledger()).isEmpty();
    }

    @Test
    @DisplayName("保護原資がない保証だけの予約でも準備できず、準備無しの閉鎖も拒否する")
    void rejectsClosureWithHeldReservation() {
        // Given
        PointAccount account = reserved(100, 80).revoke(100, NOW).account();

        // When・Then
        Assertions.assertThat(account.reserved()).isEqualTo(80);
        Assertions.assertThat(account.reservations().getFirst().protectedPrincipal()).isZero();
        Assertions.assertThatThrownBy(() -> account.prepareClosure(NOW)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> account.commitClosure(NOW)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> account.abortClosure(NOW)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("正残高を精算し、旧口座を再開も再付与もできない状態にする")
    void settlesPrincipal() {
        // Given
        PointAccount prepared = PointAccount.empty(MEMBER_ID).earn(100, NOW).account().prepareClosure(NOW).account();

        // When
        PointMutation committed = prepared.commitClosure(NOW.plusSeconds(1));

        // Then
        PointAccount closed = committed.account();
        Assertions.assertThat(closed.state()).isEqualTo(PointAccountState.CLOSED);
        Assertions.assertThat(closed.balance()).isZero();
        Assertions.assertThat(closed.availablePrincipal()).isZero();
        Assertions.assertThat(closed.realizedDebt()).isZero();
        Assertions.assertThat(closed.availableAt(NOW, true)).isZero();
        Assertions.assertThat(closed.version()).isEqualTo(prepared.version() + 1);
        Assertions.assertThat(committed.ledger()).extracting(PointLedgerDelta::kind)
                .containsExactly(PointTransactionKind.WITHDRAW_SETTLE);
        Assertions.assertThat(committed.ledger()).extracting(PointLedgerDelta::balanceDelta).containsExactly(-100L);
        Assertions.assertThat(committed.ledger()).extracting(PointLedgerDelta::availablePrincipalDelta).containsExactly(-100L);
        Assertions.assertThat(closed.expire(EXPIRED).account()).isSameAs(closed);
        Assertions.assertThatThrownBy(() -> closed.abortClosure(NOW)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> closed.prepareClosure(NOW)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> closed.commitClosure(NOW)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> closed.earn(10, NOW)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> closed.returnPoints(10, 1, NOW)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> closed.revoke(10, NOW)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(PointAccount.empty(UUID.randomUUID()).balance()).isZero();
    }

    @Test
    @DisplayName("負残債は準備と期限経過で消えず、閉鎖の精算によってのみ0となる")
    void settlesDebt() {
        // Given
        PointAccount prepared = PointAccount.empty(MEMBER_ID).earn(10, NOW).account().revoke(40, NOW)
                .account().prepareClosure(NOW).account();

        // When
        PointMutation committed = prepared.commitClosure(EXPIRED);

        // Then
        Assertions.assertThat(prepared.realizedDebt()).isEqualTo(30);
        Assertions.assertThat(committed.account().balance()).isZero();
        Assertions.assertThat(committed.account().realizedDebt()).isZero();
        Assertions.assertThat(committed.ledger()).extracting(PointLedgerDelta::kind)
                .containsExactly(PointTransactionKind.EXPIRE, PointTransactionKind.WITHDRAW_SETTLE);
        Assertions.assertThat(committed.ledger()).extracting(PointLedgerDelta::balanceDelta).containsExactly(0L, 30L);
        Assertions.assertThat(committed.ledger()).extracting(PointLedgerDelta::realizedDebtDelta).containsExactly(0L, -30L);
    }

    @Test
    @DisplayName("準備中に期限が到来すれば通常失効を先に記録し、取消でも失効原資は復活しない")
    void doesNotRestoreExpiredBalance() {
        // Given
        PointAccount prepared = PointAccount.empty(MEMBER_ID).earn(100, NOW).account().prepareClosure(NOW).account();

        // When
        PointMutation aborted = prepared.abortClosure(EXPIRED);
        PointMutation committed = prepared.commitClosure(EXPIRED);

        // Then
        Assertions.assertThat(aborted.account().balance()).isZero();
        Assertions.assertThat(aborted.account().state()).isEqualTo(PointAccountState.ACTIVE);
        Assertions.assertThat(aborted.ledger()).extracting(PointLedgerDelta::kind).containsExactly(PointTransactionKind.EXPIRE);
        Assertions.assertThat(committed.account().state()).isEqualTo(PointAccountState.CLOSED);
        Assertions.assertThat(committed.ledger()).extracting(PointLedgerDelta::kind)
                .containsExactly(PointTransactionKind.EXPIRE, PointTransactionKind.WITHDRAW_SETTLE);
        Assertions.assertThat(committed.ledger()).extracting(PointLedgerDelta::balanceDelta).containsExactly(-100L, 0L);
    }

    @Test
    @DisplayName("未付与の空口座も閉鎖履歴を記録でき、精算履歴のない閉鎖への直接変更は拒否する")
    void settlesEmptyAccountAndRejectsForgedMutation() {
        // Given
        PointAccount active = PointAccount.empty(MEMBER_ID);
        PointAccount prepared = active.prepareClosure(NOW).account();

        // When
        PointMutation committed = prepared.commitClosure(NOW);

        // Then
        Assertions.assertThat(committed.account().currentEpoch()).isNull();
        Assertions.assertThat(committed.ledger()).extracting(PointLedgerDelta::kind)
                .containsExactly(PointTransactionKind.WITHDRAW_SETTLE);
        Assertions.assertThat(committed.ledger()).extracting(PointLedgerDelta::balanceDelta).containsExactly(0L);
        Assertions.assertThatThrownBy(() -> new PointMutation(prepared, committed.account(), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointMutation(active, committed.account(), committed.ledger()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("手動新規付与は初回世代・期限延長・失効後新世代をADJUSTとして記録する")
    void adjustsNewEarn() {
        // Given
        PointAccount empty = PointAccount.empty(MEMBER_ID);
        Instant later = NOW.plusSeconds(86400);

        // When
        PointMutation first = empty.adjust(50, AdjustmentKind.NEW_EARN, NOW);
        PointMutation extended = first.account().adjust(10, AdjustmentKind.NEW_EARN, later);
        PointMutation opened = extended.account().adjust(20, AdjustmentKind.NEW_EARN,
                EXPIRED.plusSeconds(86400));

        // Then
        Assertions.assertThat(first.adjustmentKind()).isEqualTo(AdjustmentKind.NEW_EARN);
        Assertions.assertThat(first.ledger()).extracting(PointLedgerDelta::kind).containsExactly(PointTransactionKind.ADJUST);
        Assertions.assertThat(first.account().validityPeriods().getFirst().openedAt()).isEqualTo(NOW);
        Assertions.assertThat(extended.account().validityPeriods().getFirst().lastEarnedOn()).isEqualTo(LocalDate.of(2027, 1, 2));
        Assertions.assertThat(opened.ledger()).extracting(PointLedgerDelta::kind)
                .containsExactly(PointTransactionKind.EXPIRE, PointTransactionKind.ADJUST);
        Assertions.assertThat(opened.account().balance()).isEqualTo(20);
        Assertions.assertThat(opened.account().currentEpoch()).isEqualTo(2L);
    }

    @Test
    @DisplayName("負残債全額相殺でも明示新規付与は世代を開き、訂正では延長しない")
    void offsetsDebtWithoutCorrectionExtension() {
        // Given
        PointAccount debt = PointAccount.empty(MEMBER_ID).revoke(50, NOW).account();

        // When
        PointMutation earned = debt.adjust(20, AdjustmentKind.NEW_EARN, NOW);
        PointMutation corrected = earned.account().adjust(40, AdjustmentKind.CORRECTION, NOW.plusSeconds(86400));

        // Then
        Assertions.assertThat(earned.account().balance()).isEqualTo(-30);
        Assertions.assertThat(earned.account().validityPeriods()).hasSize(1);
        Assertions.assertThat(corrected.account().balance()).isEqualTo(10);
        Assertions.assertThat(corrected.account().realizedDebt()).isZero();
        Assertions.assertThat(corrected.account().validityPeriods()).isEqualTo(earned.account().validityPeriods());
        Assertions.assertThat(corrected.ledger()).extracting(PointLedgerDelta::kind).containsExactly(PointTransactionKind.ADJUST);
    }

    @Test
    @DisplayName("負訂正は未予約原資、保護原資、負残債の順で減算し、予約保証額と期限は保持する")
    void correctsNegativeWithHeldPrincipal() {
        // Given
        PointAccount held = reserved(100, 80);

        // When
        PointMutation corrected = held.adjust(-120, AdjustmentKind.CORRECTION, NOW);

        // Then
        Assertions.assertThat(corrected.account().reserved()).isEqualTo(80);
        Assertions.assertThat(corrected.account().balance()).isEqualTo(-20);
        Assertions.assertThat(corrected.account().realizedDebt()).isEqualTo(20);
        Assertions.assertThat(corrected.account().reservations().getFirst().protectedPrincipal()).isZero();
        Assertions.assertThat(corrected.account().validityPeriods()).isEqualTo(held.validityPeriods());
        Assertions.assertThat(corrected.ledger()).extracting(PointLedgerDelta::kind).containsExactly(PointTransactionKind.ADJUST);
    }

    @Test
    @DisplayName("失効済世代の予約保護原資も負訂正の対象となり、期限当日の訂正は延長しない")
    void correctsClosedEpochPrincipalOnCurrentExpiryDay() {
        // Given
        PointAccount account = reserved(100, 80).earn(10, EXPIRED).account();
        Instant deadline = Instant.parse("2029-01-02T14:59:59Z");

        // When
        PointMutation corrected = account.adjust(-50, AdjustmentKind.CORRECTION, deadline);

        // Then
        Assertions.assertThat(corrected.account().balance()).isEqualTo(40);
        Assertions.assertThat(corrected.account().availablePrincipal()).isZero();
        Assertions.assertThat(corrected.account().reservations().getFirst().protectedPrincipal()).isEqualTo(40);
        Assertions.assertThat(corrected.account().reserved()).isEqualTo(80);
        Assertions.assertThat(corrected.account().validityPeriods()).isEqualTo(account.validityPeriods());
    }

    @Test
    @DisplayName("世代なし・期限切れの訂正と不正な手動調整を拒否する")
    void rejectsInvalidAdjustments() {
        // Given
        PointAccount empty = PointAccount.empty(MEMBER_ID);
        PointAccount earned = empty.earn(50, NOW).account();
        PointAccount closed = new PointAccount(MEMBER_ID, 0, 0, 0, 0,
                PointAccountState.CLOSED, 0, null, List.of(), List.of());

        // When・Then
        Assertions.assertThatThrownBy(() -> empty.adjust(10, AdjustmentKind.CORRECTION, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> earned.adjust(-10, AdjustmentKind.CORRECTION, EXPIRED))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> earned.adjust(10, AdjustmentKind.CORRECTION, NOW.minusSeconds(1)))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> earned.adjust(-1, AdjustmentKind.NEW_EARN, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> earned.adjust(0, AdjustmentKind.CORRECTION, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> earned.adjust(1, null, NOW)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> earned.adjust(PointAmounts.MAX, AdjustmentKind.NEW_EARN, NOW))
                .isInstanceOf(ArithmeticException.class);
        Assertions.assertThatThrownBy(() -> closed.adjust(1, AdjustmentKind.NEW_EARN, NOW))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("負残債を次の付与で相殺し、残額だけを利用できる")
    void offsetsDebt() {
        // Given
        PointAccount account = PointAccount.empty(MEMBER_ID).earn(20, NOW).account();

        // When
        PointAccount revoked = account.revoke(50, NOW).account();
        PointAccount earned = revoked.earn(40, NOW).account();

        // Then
        Assertions.assertThat(revoked.balance()).isEqualTo(-30);
        Assertions.assertThat(revoked.realizedDebt()).isEqualTo(30);
        Assertions.assertThat(revoked.availableAt(NOW, true)).isZero();
        Assertions.assertThat(earned.balance()).isEqualTo(10);
        Assertions.assertThat(earned.availablePrincipal()).isEqualTo(10);
        Assertions.assertThat(earned.realizedDebt()).isZero();
        Assertions.assertThat(earned.availableAt(NOW, false)).isZero();
        Assertions.assertThat(earned.availableAt(NOW, true)).isEqualTo(10);
    }

    @Test
    @DisplayName("JSTの閏日と期限最終日を区別し、GETは失効状態を書き換えない")
    void respectsJstExpiry() {
        // Given
        Instant leap = Instant.parse("2028-02-28T15:00:00Z");
        Instant lastInstant = Instant.parse("2029-02-28T14:59:59.999Z");
        Instant expired = Instant.parse("2029-02-28T15:00:00Z");
        PointAccount account = PointAccount.empty(MEMBER_ID).earn(100, leap).account();

        // When・Then
        Assertions.assertThat(account.availableAt(lastInstant, true)).isEqualTo(100);
        Assertions.assertThat(account.availableAt(expired, true)).isZero();
        Assertions.assertThat(account.balance()).isEqualTo(100);
        Assertions.assertThat(account.validityPeriods().getFirst().closedAt()).isNull();
        PointMutation mutation = account.expire(expired);
        Assertions.assertThat(mutation.account().balance()).isZero();
        Assertions.assertThat(mutation.account().validityPeriods().getFirst().closedAt()).isEqualTo(expired);
        Assertions.assertThat(mutation.ledger()).extracting(PointLedgerDelta::balanceDelta).containsExactly(-100L);
        Assertions.assertThat(mutation.account().expire(expired).ledger()).isEmpty();
    }

    @Test
    @DisplayName("期限後も予約保証は保護され、消費で初めて不足分が負残債になる")
    void protectsReservation() {
        // Given
        PointAccount account = reserved(100, 80).revoke(50, NOW).account();

        // When
        PointAccount expired = account.expire(EXPIRED).account();
        PointAccount bound = bind(expired, FIRST_ID, ORDER_ID, EXPIRED);
        PointMutation consumed = bound.consume(FIRST_ID, ORDER_ID, EXPIRED);

        // Then
        Assertions.assertThat(account.balance()).isEqualTo(50);
        Assertions.assertThat(account.reserved()).isEqualTo(80);
        Assertions.assertThat(account.reservations().getFirst().protectedPrincipal()).isEqualTo(50);
        Assertions.assertThat(expired.realizedDebt()).isZero();
        Assertions.assertThat(expired.balance()).isEqualTo(50);
        Assertions.assertThat(consumed.account().balance()).isEqualTo(-30);
        Assertions.assertThat(consumed.account().realizedDebt()).isEqualTo(30);
        Assertions.assertThat(consumed.account().reserved()).isZero();
        Assertions.assertThat(consumed.account().reservations().getFirst().state()).isEqualTo(PointReservationState.CONSUMED);
        Assertions.assertThat(consumed.ledger()).extracting(PointLedgerDelta::balanceDelta).containsExactly(-80L);
        Assertions.assertThatThrownBy(() -> consumed.account().releaseOrder(FIRST_ID, ORDER_ID, EXPIRED)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("閉鎖済世代の解除は実在原資だけ失効させ、新しい付与や負残債は巻き込まない")
    void releasesClosedPrincipalOnly() {
        // Given
        PointAccount account = reserved(100, 80).revoke(50, NOW).account().earn(40, EXPIRED).account();

        // When
        PointMutation mutation = account.releaseCompensation(FIRST_ID, EXPIRED);

        // Then
        Assertions.assertThat(account.balance()).isEqualTo(90);
        Assertions.assertThat(account.currentEpoch()).isEqualTo(2L);
        Assertions.assertThat(mutation.account().balance()).isEqualTo(40);
        Assertions.assertThat(mutation.account().availablePrincipal()).isEqualTo(40);
        Assertions.assertThat(mutation.account().realizedDebt()).isZero();
        Assertions.assertThat(mutation.ledger()).extracting(PointLedgerDelta::kind)
                .containsExactly(PointTransactionKind.RELEASE, PointTransactionKind.EXPIRE);
        Assertions.assertThat(mutation.ledger()).extracting(PointLedgerDelta::balanceDelta).containsExactly(0L, -50L);
        Assertions.assertThat(mutation.ledger()).extracting(PointLedgerDelta::reservedDelta).containsExactly(-80L, 0L);
        Assertions.assertThat(mutation.ledger().getLast().principalChanges()).extracting(PointLedgerDelta.PrincipalChange::principalDelta)
                .containsExactly(-50L);
    }

    @Test
    @DisplayName("複数予約の取消充当順を固定し、消費は他予約の原資を奪わない")
    void prioritizesNewerReservation() {
        // Given
        PointAccount account = reserved(100, 50);
        PointAccount held = account.reserve(SECOND_ID, "second", UUID.randomUUID(), UUID.randomUUID(),
                30, true, NOW.plusSeconds(1)).account();
        PointAccount revoked = held.revoke(50, NOW.plusSeconds(2)).account();

        // When
        PointAccount bound = bind(revoked, SECOND_ID, ORDER_ID, NOW.plusSeconds(3));
        PointMutation consumed = bound.consume(SECOND_ID, ORDER_ID, NOW.plusSeconds(3));

        // Then
        Assertions.assertThat(revoked.reservations()).extracting(PointReservation::protectedPrincipal).containsExactly(50L, 0L);
        Assertions.assertThat(consumed.account().reservations().getFirst().protectedPrincipal()).isEqualTo(50);
        Assertions.assertThat(consumed.account().realizedDebt()).isEqualTo(30);
        Assertions.assertThat(consumed.account().balance()).isEqualTo(20);
        Assertions.assertThat(consumed.account().reserved()).isEqualTo(50);
        Assertions.assertThat(consumed.account().availableAt(NOW, true)).isZero();
        PointAccount released = consumed.account().releaseCompensation(FIRST_ID, NOW.plusSeconds(4)).account();
        Assertions.assertThat(released.realizedDebt()).isZero();
        Assertions.assertThat(released.availablePrincipal()).isEqualTo(20);
        Assertions.assertThat(released.balance()).isEqualTo(20);
    }

    @Test
    @DisplayName("現世代の未予約原資全額を失効し、予約の未充足分で相殺しない")
    void expiresActualPrincipalNotAvailableBalance() {
        // Given
        PointAccount account = reserved(100, 80).revoke(80, NOW).account().earn(40, EXPIRED).account();
        Instant nextExpiry = Instant.parse("2029-01-02T15:00:00Z");

        // When
        PointMutation mutation = account.expire(nextExpiry);

        // Then
        Assertions.assertThat(account.availableAt(EXPIRED, true)).isZero();
        Assertions.assertThat(account.availablePrincipal()).isEqualTo(40);
        Assertions.assertThat(mutation.ledger()).extracting(PointLedgerDelta::balanceDelta).containsExactly(-40L);
        Assertions.assertThat(mutation.account().reserved()).isEqualTo(80);
        Assertions.assertThat(mutation.account().realizedDebt()).isZero();
    }

    @Test
    @DisplayName("付与0・返還は期限を延長せず、閉鎖済世代の返還は同額失効する")
    void returnsWithoutExtendingExpiry() {
        // Given
        PointAccount account = bind(reserved(100, 80), FIRST_ID, ORDER_ID, NOW)
                .consume(FIRST_ID, ORDER_ID, NOW).account();
        Instant later = NOW.plusSeconds(86400);

        // When
        PointAccount zeroEarned = account.earn(0, later).account();
        PointAccount returned = zeroEarned.returnPoints(10, 1, later).account();
        PointAccount newEpoch = returned.earn(5, EXPIRED).account();
        PointMutation closedReturn = newEpoch.returnPoints(10, 1, EXPIRED);

        // Then
        Assertions.assertThat(returned.validityPeriods().getFirst().lastEarnedOn()).isEqualTo(LocalDate.of(2027, 1, 1));
        Assertions.assertThat(returned.availablePrincipal()).isEqualTo(30);
        Assertions.assertThat(closedReturn.account().balance()).isEqualTo(5);
        Assertions.assertThat(closedReturn.account().availablePrincipal()).isEqualTo(5);
        Assertions.assertThat(closedReturn.ledger()).extracting(PointLedgerDelta::kind)
                .containsExactly(PointTransactionKind.RETURN, PointTransactionKind.EXPIRE);
        Assertions.assertThat(closedReturn.ledger()).extracting(PointLedgerDelta::balanceDelta).containsExactly(10L, -10L);
    }

    @Test
    @DisplayName("合計上限、負残高下限、予約資格、不正な復元と既存IDを検証する")
    void validatesNumericAndRestorationBoundaries() {
        // Given
        PointAccount account = PointAccount.empty(MEMBER_ID).earn(PointAmounts.MAX, NOW).account();
        PointAccount debt = PointAccount.empty(MEMBER_ID).revoke(PointAmounts.MAX, NOW).account();
        List<PointValidityPeriod> periods = new ArrayList<>(account.validityPeriods());

        // When・Then
        Assertions.assertThat(account.memberId()).isEqualTo(MEMBER_ID);
        Assertions.assertThatThrownBy(() -> account.earn(1, NOW)).isInstanceOf(ArithmeticException.class);
        Assertions.assertThatThrownBy(() -> debt.revoke(1, NOW)).isInstanceOf(ArithmeticException.class);
        Assertions.assertThatThrownBy(() -> account.reserve(FIRST_ID, "key", UUID.randomUUID(), UUID.randomUUID(),
                1, false, NOW)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> account.reserve(UUID.randomUUID(), "key", UUID.randomUUID(), UUID.randomUUID(),
                1, true, NOW)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointAccount(MEMBER_ID, 0, 1, 0, 0,
                PointAccountState.ACTIVE, 0, 1L, periods, List.of())).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointAccount(null, 0, 0, 0, 0,
                PointAccountState.ACTIVE, 0, null, List.of(), List.of())).isInstanceOf(ConstraintViolationException.class);
        PointAccount restored = new PointAccount(MEMBER_ID, PointAmounts.MAX, PointAmounts.MAX, 0, 0,
                PointAccountState.ACTIVE, 0, 1L, periods, List.of());
        periods.clear();
        Assertions.assertThat(restored.validityPeriods()).hasSize(1);
        Assertions.assertThatThrownBy(() -> restored.validityPeriods().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("注文成立で予約の会員・Checkout・利用数・注文IDを固定し、相反更新を拒否する")
    void bindsOrderBeforeConsumption() {
        // Given
        PointAccount account = reserved(100, 80);
        PointReservation reservation = account.reservations().getFirst();

        // When・Then
        Assertions.assertThatThrownBy(() -> account.consume(FIRST_ID, ORDER_ID, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> account.bindOrder(FIRST_ID, ORDER_ID, UUID.randomUUID(),
                reservation.checkoutId(), 80, NOW)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> account.bindOrder(FIRST_ID, ORDER_ID, MEMBER_ID,
                UUID.randomUUID(), 80, NOW)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> account.bindOrder(FIRST_ID, ORDER_ID, MEMBER_ID,
                reservation.checkoutId(), 79, NOW)).isInstanceOf(IllegalArgumentException.class);
        PointAccount bound = bind(account, FIRST_ID, ORDER_ID, NOW);
        Assertions.assertThat(bound.reservations().getFirst().orderId()).isEqualTo(ORDER_ID);
        Assertions.assertThat(bind(bound, FIRST_ID, ORDER_ID, NOW)).isSameAs(bound);
        Assertions.assertThatThrownBy(() -> bind(bound, FIRST_ID, OTHER_ORDER_ID, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> bound.consume(FIRST_ID, OTHER_ORDER_ID, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> bound.releaseCompensation(FIRST_ID, NOW))
                .isInstanceOf(IllegalStateException.class);
        PointAccount consumed = bound.consume(FIRST_ID, ORDER_ID, NOW).account();
        Assertions.assertThat(consumed.reservations().getFirst().state()).isEqualTo(PointReservationState.CONSUMED);
        Assertions.assertThat(consumed.reservations().getFirst().orderId()).isEqualTo(ORDER_ID);
    }

    @Test
    @DisplayName("遅延OrderAcceptedより先に注文取消を固定解放し、遅延成立で予約を復活させない")
    void releasesBeforeDelayedAcceptance() {
        // Given
        PointAccount account = reserved(100, 80);

        // When
        PointAccount cancelled = account.releaseOrder(FIRST_ID, ORDER_ID, NOW).account();
        PointAccount compensated = account.releaseCompensation(FIRST_ID, NOW).account();

        // Then
        Assertions.assertThat(cancelled.reservations().getFirst().orderId()).isEqualTo(ORDER_ID);
        Assertions.assertThat(cancelled.reservations().getFirst().state()).isEqualTo(PointReservationState.RELEASED);
        Assertions.assertThat(bind(cancelled, FIRST_ID, ORDER_ID, NOW)).isSameAs(cancelled);
        Assertions.assertThatThrownBy(() -> bind(cancelled, FIRST_ID, OTHER_ORDER_ID, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> cancelled.consume(FIRST_ID, ORDER_ID, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(compensated.reservations().getFirst().orderId()).isNull();
        Assertions.assertThatThrownBy(() -> bind(compensated, FIRST_ID, ORDER_ID, NOW))
                .isInstanceOf(IllegalStateException.class);
        PointAccount bound = bind(account, FIRST_ID, ORDER_ID, NOW);
        Assertions.assertThatThrownBy(() -> bound.releaseOrder(FIRST_ID, OTHER_ORDER_ID, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> account.releaseOrder(FIRST_ID, null, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("世代初回付与時刻は延長で変わらず、復元時の世代外予約と閉鎖前の次世代を拒否する")
    void validatesEpochChronology() {
        // Given
        PointAccount account = reserved(100, 80);
        Instant extension = NOW.plusSeconds(86400);
        PointAccount extended = account.earn(40, extension).account();
        PointValidityPeriod period = extended.validityPeriods().getFirst();
        PointReservation reservation = extended.reservations().getFirst();
        Instant actualClosure = EXPIRED.plusSeconds(86400 * 4);
        PointAccount closed = account.expire(actualClosure).account();
        PointValidityPeriod prior = closed.validityPeriods().getFirst();
        PointValidityPeriod earlyNext = PointValidityPeriod.open(2, EXPIRED);

        // When・Then
        Assertions.assertThat(period.openedAt()).isEqualTo(NOW);
        Assertions.assertThat(period.lastEarnedOn()).isEqualTo(LocalDate.of(2027, 1, 2));
        Assertions.assertThat(extended.reservations().getFirst().reservedAt()).isEqualTo(NOW);
        PointReservation tooEarly = new PointReservation(reservation.id(), MEMBER_ID, reservation.reservationKey(),
                reservation.checkoutId(), reservation.attemptId(), null, 80, 80, NOW.minusSeconds(1), 1,
                PointReservationState.HELD, 0);
        Assertions.assertThatThrownBy(() -> new PointAccount(MEMBER_ID, 140, 60, 0, 80, PointAccountState.ACTIVE,
                2, 1L, List.of(period), List.of(tooEarly))).isInstanceOf(IllegalArgumentException.class);
        PointReservation tooLate = new PointReservation(reservation.id(), MEMBER_ID, reservation.reservationKey(),
                reservation.checkoutId(), reservation.attemptId(), null, 80, 80, actualClosure, 1,
                PointReservationState.HELD, 0);
        Assertions.assertThatThrownBy(() -> new PointAccount(MEMBER_ID, 80, 0, 0, 80, PointAccountState.ACTIVE,
                2, 1L, List.of(prior), List.of(tooLate))).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new PointAccount(MEMBER_ID, 80, 0, 0, 80, PointAccountState.ACTIVE,
                2, 2L, List.of(prior, earlyNext), closed.reservations())).isInstanceOf(IllegalArgumentException.class);
        PointAccount actualNext = closed.earn(5, actualClosure).account();
        Assertions.assertThat(actualNext.validityPeriods().getLast().openedAt()).isEqualTo(actualClosure);
        Assertions.assertThat(actualNext.returnPoints(1, 1, actualClosure).account().balance()).isEqualTo(85);
    }

    @Test
    @DisplayName("予約順の違いは同じ口座スナップショットとして扱う")
    void matchesSnapshotRegardlessOfReservationOrder() {
        // Given
        PointAccount account = reserved(100, 50).reserve(SECOND_ID, "second", UUID.randomUUID(), UUID.randomUUID(),
                30, true, NOW).account();
        PointAccount reordered = new PointAccount(account.memberId(), account.balance(), account.availablePrincipal(),
                account.realizedDebt(), account.reserved(), account.state(), account.version(), account.currentEpoch(),
                account.validityPeriods(), account.reservations().reversed());

        // When・Then
        Assertions.assertThat(account).isNotEqualTo(reordered);
        Assertions.assertThat(account.hasSameSnapshotAs(reordered)).isTrue();
        Assertions.assertThat(reordered.hasSameSnapshotAs(account)).isTrue();
    }

    @Test
    @DisplayName("同じ金額でも注文紐付け、更新版、会員が異なる口座は別のスナップショットとなる")
    void distinguishesSnapshotBusinessState() {
        // Given
        PointAccount account = reserved(100, 80);
        PointAccount firstBound = bind(account, FIRST_ID, ORDER_ID, NOW);
        PointAccount secondBound = bind(account, FIRST_ID, OTHER_ORDER_ID, NOW);
        PointAccount differentVersion = new PointAccount(account.memberId(), account.balance(), account.availablePrincipal(),
                account.realizedDebt(), account.reserved(), account.state(), account.version() + 1, account.currentEpoch(),
                account.validityPeriods(), account.reservations());
        PointAccount empty = PointAccount.empty(MEMBER_ID);

        // When・Then
        Assertions.assertThat(firstBound.hasSameSnapshotAs(secondBound)).isFalse();
        Assertions.assertThat(account.hasSameSnapshotAs(differentVersion)).isFalse();
        Assertions.assertThat(empty.hasSameSnapshotAs(PointAccount.empty(OTHER_ORDER_ID))).isFalse();
        Assertions.assertThat(empty.hasSameSnapshotAs(PointAccount.empty(MEMBER_ID))).isTrue();
    }

    @Test
    @DisplayName("期限世代の状態と並びの違いは別の口座スナップショットとなる")
    void distinguishesSnapshotValidityPeriods() {
        // Given
        PointAccount account = PointAccount.empty(MEMBER_ID).earn(100, NOW).account().earn(10, EXPIRED).account();
        PointAccount reordered = new PointAccount(account.memberId(), account.balance(), account.availablePrincipal(),
                account.realizedDebt(), account.reserved(), account.state(), account.version(), account.currentEpoch(),
                account.validityPeriods().reversed(), account.reservations());
        PointAccount differentValidity = PointAccount.empty(MEMBER_ID).earn(100, NOW).account()
                .earn(10, EXPIRED.plusSeconds(86400)).account();

        // When・Then
        Assertions.assertThat(account.hasSameSnapshotAs(reordered)).isFalse();
        Assertions.assertThat(account.hasSameSnapshotAs(differentValidity)).isFalse();
    }

    private static PointAccount bind(PointAccount account, UUID reservationId, UUID orderId, Instant now) {
        PointReservation reservation = account.reservations().stream().filter(candidate -> candidate.id().equals(reservationId))
                .findFirst().orElseThrow();
        return account.bindOrder(reservationId, orderId, account.memberId(), reservation.checkoutId(), reservation.amount(), now)
                .account();
    }

    private static PointAccount reserved(long earned, long points) {
        return PointAccount.empty(MEMBER_ID).earn(earned, NOW).account()
                .reserve(FIRST_ID, "first", UUID.randomUUID(), UUID.randomUUID(), points, true, NOW).account();
    }
}
