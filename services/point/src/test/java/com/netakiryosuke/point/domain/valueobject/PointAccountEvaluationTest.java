package com.netakiryosuke.point.domain.valueobject;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointValidityPeriod;
import com.netakiryosuke.point.domain.shared.PointAmounts;
import jakarta.validation.ConstraintViolationException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PointAccountEvaluationTest {
    private static final UUID MEMBER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID RESERVATION_ID = UUID.fromString("0195f8ab-1234-7000-8000-000000000001");
    private static final Instant EARNED_AT = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant EXPIRED_AT = Instant.parse("2028-01-01T15:00:00Z");

    @Test
    @DisplayName("評価時刻と資格から利用可能数だけを算出し保存残高と予約を保持する")
    void evaluatesCurrentAvailability() {
        // Given
        PointAccount account = reservedAccount();
        Instant evaluatedAt = EARNED_AT.plusSeconds(1);

        // When
        PointAccountEvaluation evaluation = new PointAccountEvaluation(account, evaluatedAt, true);

        // Then
        Assertions.assertThat(evaluation.account()).isSameAs(account);
        Assertions.assertThat(evaluation.evaluatedAt()).isEqualTo(evaluatedAt);
        Assertions.assertThat(evaluation.memberCanRedeem()).isTrue();
        Assertions.assertThat(evaluation.available()).isEqualTo(30);
        Assertions.assertThat(account.balance()).isEqualTo(100);
        Assertions.assertThat(account.availablePrincipal()).isEqualTo(30);
        Assertions.assertThat(account.reserved()).isEqualTo(70);
        Assertions.assertThat(account.version()).isEqualTo(2);
        Assertions.assertThat(evaluation.validThrough()).isEqualTo(LocalDate.of(2028, 1, 1));
    }

    @Test
    @DisplayName("JST期限当日まで有効とし期限経過後も保存値と実閉鎖未記録を変えない")
    void evaluatesJstExpiryWithoutMutation() {
        // Given
        PointAccount account = reservedAccount();
        PointAccountEvaluation lastValid = new PointAccountEvaluation(account, EXPIRED_AT.minusNanos(1), true);

        // When
        PointAccountEvaluation expired = new PointAccountEvaluation(account, EXPIRED_AT, true);

        // Then
        Assertions.assertThat(lastValid.available()).isEqualTo(30);
        Assertions.assertThat(expired.available()).isZero();
        Assertions.assertThat(expired.account()).isSameAs(account);
        Assertions.assertThat(account.balance()).isEqualTo(100);
        Assertions.assertThat(account.availablePrincipal()).isEqualTo(30);
        Assertions.assertThat(account.reserved()).isEqualTo(70);
        Assertions.assertThat(account.version()).isEqualTo(2);
        Assertions.assertThat(expired.validThrough()).isEqualTo(lastValid.validThrough());
        Assertions.assertThat(expired.validityPeriods().getFirst().closedAt()).isNull();
    }

    @Test
    @DisplayName("利用資格なしおよび非ACTIVE口座では評価額が0でも保存属性を失わない")
    void evaluatesIneligibleAndNonActiveAccounts() {
        // Given
        PointAccount active = PointAccount.empty(MEMBER_ID).earn(100, EARNED_AT).account();
        PointAccount prepared = new PointAccount(MEMBER_ID, 100, 100, 0, 0,
                PointAccountState.PREPARED, active.version(), active.currentEpoch(), active.validityPeriods(), List.of());
        PointAccount expired = active.expire(EXPIRED_AT).account();
        PointAccount closed = new PointAccount(MEMBER_ID, 0, 0, 0, 0,
                PointAccountState.CLOSED, expired.version(), expired.currentEpoch(), expired.validityPeriods(), List.of());

        // When
        PointAccountEvaluation ineligible = new PointAccountEvaluation(active, EARNED_AT, false);
        PointAccountEvaluation preparedEvaluation = new PointAccountEvaluation(prepared, EARNED_AT, true);
        PointAccountEvaluation closedEvaluation = new PointAccountEvaluation(closed, EXPIRED_AT, true);

        // Then
        Assertions.assertThat(ineligible.available()).isZero();
        Assertions.assertThat(ineligible.account().balance()).isEqualTo(100);
        Assertions.assertThat(preparedEvaluation.available()).isZero();
        Assertions.assertThat(preparedEvaluation.account().availablePrincipal()).isEqualTo(100);
        Assertions.assertThat(closedEvaluation.available()).isZero();
        Assertions.assertThat(closedEvaluation.validThrough()).isEqualTo(LocalDate.of(2028, 1, 1));
        Assertions.assertThat(closedEvaluation.validityPeriods().getFirst().closedAt()).isEqualTo(EXPIRED_AT);
    }

    @Test
    @DisplayName("未付与口座と負残高は期限を補完せず利用可能0を返す")
    void evaluatesEmptyAndDebtAccounts() {
        // Given
        PointAccount empty = PointAccount.empty(MEMBER_ID);
        PointAccount debt = empty.revoke(PointAmounts.MAX, EARNED_AT).account();

        // When
        PointAccountEvaluation emptyEvaluation = new PointAccountEvaluation(empty, EARNED_AT, true);
        PointAccountEvaluation debtEvaluation = new PointAccountEvaluation(debt, EARNED_AT, true);

        // Then
        Assertions.assertThat(emptyEvaluation.available()).isZero();
        Assertions.assertThat(emptyEvaluation.validThrough()).isNull();
        Assertions.assertThat(emptyEvaluation.validityPeriods()).isEmpty();
        Assertions.assertThat(debtEvaluation.available()).isZero();
        Assertions.assertThat(debtEvaluation.account().balance()).isEqualTo(-PointAmounts.MAX);
        Assertions.assertThat(debtEvaluation.account().realizedDebt()).isEqualTo(PointAmounts.MAX);
        Assertions.assertThat(debtEvaluation.validThrough()).isNull();
    }

    @Test
    @DisplayName("未充足予約を含む原資・債務・評価額の大小を混同せず上限値も正確に評価する")
    void evaluatesProtectedPrincipalAndNumericBoundary() {
        // Given
        PointAccount shortage = reservedAccount().revoke(80, EARNED_AT).account();
        PointAccount maximum = PointAccount.empty(MEMBER_ID).earn(PointAmounts.MAX, EARNED_AT).account();

        // When
        PointAccountEvaluation shortageEvaluation = new PointAccountEvaluation(shortage, EARNED_AT, true);
        PointAccountEvaluation maximumEvaluation = new PointAccountEvaluation(maximum, EARNED_AT, true);

        // Then
        Assertions.assertThat(shortageEvaluation.available()).isZero();
        Assertions.assertThat(shortageEvaluation.account().balance()).isEqualTo(20);
        Assertions.assertThat(shortageEvaluation.account().reserved()).isEqualTo(70);
        Assertions.assertThat(shortageEvaluation.account().realizedDebt()).isZero();
        Assertions.assertThat(maximumEvaluation.available()).isEqualTo(PointAmounts.MAX);
    }

    @Test
    @DisplayName("期限履歴を世代順に返し初回付与・実閉鎖・現在世代期限を保存値のまま維持する")
    void returnsOrderedValidityHistory() {
        // Given
        PointAccount renewed = PointAccount.empty(MEMBER_ID).earn(10, EARNED_AT).account()
                .earn(20, EXPIRED_AT).account();
        PointValidityPeriod first = renewed.validityPeriods().getFirst();
        PointValidityPeriod second = renewed.validityPeriods().getLast();
        PointAccount restored = new PointAccount(MEMBER_ID, renewed.balance(), renewed.availablePrincipal(),
                renewed.realizedDebt(), renewed.reserved(), renewed.state(), renewed.version(), renewed.currentEpoch(),
                List.of(second, first), renewed.reservations());

        // When
        PointAccountEvaluation evaluation = new PointAccountEvaluation(restored, EXPIRED_AT, true);

        // Then
        Assertions.assertThat(evaluation.validityPeriods()).containsExactly(first, second);
        Assertions.assertThat(evaluation.validityPeriods().getFirst().openedAt()).isEqualTo(EARNED_AT);
        Assertions.assertThat(evaluation.validityPeriods().getFirst().closedAt()).isEqualTo(EXPIRED_AT);
        Assertions.assertThat(evaluation.validThrough()).isEqualTo(second.validThrough());
        Assertions.assertThat(restored.validityPeriods()).containsExactly(second, first);
        Assertions.assertThatThrownBy(() -> evaluation.validityPeriods().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("有効期限を評価できない時刻を利用可能0へ置換しない")
    void preservesEvaluationFailure() {
        // Given
        PointAccountEvaluation evaluation = new PointAccountEvaluation(reservedAccount(), Instant.MAX, true);

        // When・Then
        Assertions.assertThatThrownBy(evaluation::available).isInstanceOf(DateTimeException.class);
    }

    @Test
    @DisplayName("口座と評価時刻なしを直接生成でも拒否し内部予約情報を文字列表現へ出さない")
    void rejectsMissingEvaluationInputAndRedacts() {
        // Given
        PointAccount account = reservedAccount();

        // When・Then
        Assertions.assertThatThrownBy(() -> new PointAccountEvaluation(null, EARNED_AT, false))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new PointAccountEvaluation(account, null, false))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(new PointAccountEvaluation(account, EARNED_AT, true).toString())
                .isEqualTo("PointAccountEvaluation[redacted]");
    }

    private static PointAccount reservedAccount() {
        return PointAccount.empty(MEMBER_ID).earn(100, EARNED_AT).account()
                .reserve(RESERVATION_ID, "private-fixture-key", UUID.randomUUID(), UUID.randomUUID(),
                        70, true, EARNED_AT).account();
    }
}
