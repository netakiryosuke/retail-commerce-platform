package com.netakiryosuke.productmaster.domain.entity;

import com.netakiryosuke.productmaster.domain.valueobject.SalesForm;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TaxRateTest {
    private static final UUID RATE_ID = UUID.fromString("018f0000-0000-7000-8000-000000000001");
    private static final UUID CLASSIFICATION_ID = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final LocalDate FIRST_DAY = LocalDate.of(2027, 1, 1);
    private static final LocalDate CHANGE_DAY = LocalDate.of(2027, 4, 1);
    private static final Instant NOW = Instant.parse("2027-03-30T15:00:00Z");
    private static final LocalDate BUSINESS_DATE = LocalDate.of(2027, 3, 31);

    @Test
    @DisplayName("設計例の改定境界では旧版の終了日と新版の開始日が一致する")
    void resolvesAdjacentPeriodsAtChangeDay() {
        // Given
        TaxRate previous = rate(800, FIRST_DAY, null);
        TaxRate successor = new TaxRate(UUID.randomUUID(), CLASSIFICATION_ID, SalesForm.DELIVERY,
                100, CHANGE_DAY, null, 0, NOW);

        // When
        TaxRate closed = previous.closeForSuccessor(CHANGE_DAY, BUSINESS_DATE, NOW);

        // Then
        Assertions.assertThat(closed.isEffectiveOn(FIRST_DAY.minusDays(1))).isFalse();
        Assertions.assertThat(closed.isEffectiveOn(FIRST_DAY)).isTrue();
        Assertions.assertThat(closed.isEffectiveOn(BUSINESS_DATE)).isTrue();
        Assertions.assertThat(closed.isEffectiveOn(CHANGE_DAY)).isFalse();
        Assertions.assertThat(successor.isEffectiveOn(BUSINESS_DATE)).isFalse();
        Assertions.assertThat(successor.isEffectiveOn(CHANGE_DAY)).isTrue();
        Assertions.assertThat(successor.isEffectiveOn(CHANGE_DAY.plusYears(1))).isTrue();
        Assertions.assertThat(closed.overlaps(successor)).isFalse();
        Assertions.assertThat(successor.overlaps(closed)).isFalse();
        Assertions.assertThat(closed.rateBps()).isEqualTo(800);
        Assertions.assertThat(successor.rateBps()).isEqualTo(100);
        Assertions.assertThat(closed.id()).isEqualTo(RATE_ID);
        Assertions.assertThat(closed.version()).isEqualTo(1);
        Assertions.assertThat(closed.updatedAt()).isEqualTo(NOW);
        Assertions.assertThat(previous.effectiveTo()).isNull();
    }

    @Test
    @DisplayName("重複は同じ税分類・販売形態の期間だけで判定する")
    void detectsScopedOverlaps() {
        // Given
        TaxRate open = rate(800, FIRST_DAY, null);
        TaxRate bounded = new TaxRate(UUID.randomUUID(), CLASSIFICATION_ID, SalesForm.DELIVERY,
                100, CHANGE_DAY, CHANGE_DAY.plusMonths(1), 0, NOW);
        TaxRate otherClassification = new TaxRate(UUID.randomUUID(), UUID.randomUUID(), SalesForm.DELIVERY,
                800, FIRST_DAY, null, 0, NOW);
        TaxRate otherForm = new TaxRate(UUID.randomUUID(), CLASSIFICATION_ID, SalesForm.TAKEOUT,
                800, FIRST_DAY, null, 0, NOW);
        TaxRate adjacent = rate(800, FIRST_DAY, CHANGE_DAY);

        // When・Then
        Assertions.assertThat(open.overlaps(bounded)).isTrue();
        Assertions.assertThat(bounded.overlaps(open)).isTrue();
        Assertions.assertThat(open.overlaps(otherClassification)).isFalse();
        Assertions.assertThat(open.overlaps(otherForm)).isFalse();
        Assertions.assertThat(adjacent.overlaps(bounded)).isFalse();
        Assertions.assertThat(bounded.overlaps(adjacent)).isFalse();
    }

    @Test
    @DisplayName("開始日と終了日の逆転・等値を拒否する")
    void rejectsInvalidPeriods() {
        // Given
        LocalDate start = CHANGE_DAY;

        // When・Then
        Assertions.assertThatThrownBy(() -> rate(800, start, start))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> rate(800, start, start.minusDays(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("未来版は税率と期間だけを変更し、識別子・分類・販売形態を維持する")
    void updatesFutureVersion() {
        // Given
        TaxRate future = rate(100, CHANGE_DAY, null);
        LocalDate newStart = CHANGE_DAY.plusDays(1);
        LocalDate newEnd = newStart.plusMonths(1);

        // When
        TaxRate updated = future.updateFuture(200, newStart, newEnd, BUSINESS_DATE, NOW);

        // Then
        Assertions.assertThat(updated.id()).isEqualTo(RATE_ID);
        Assertions.assertThat(updated.taxClassificationId()).isEqualTo(CLASSIFICATION_ID);
        Assertions.assertThat(updated.salesForm()).isEqualTo(SalesForm.DELIVERY);
        Assertions.assertThat(updated.effectiveFrom()).isEqualTo(newStart);
        Assertions.assertThat(updated.effectiveTo()).isEqualTo(newEnd);
        Assertions.assertThat(updated.rateBps()).isEqualTo(200);
        Assertions.assertThat(updated.version()).isEqualTo(1);
        Assertions.assertThat(updated.updatedAt()).isEqualTo(NOW);
        Assertions.assertThat(future.rateBps()).isEqualTo(100);
        Assertions.assertThat(future.version()).isZero();
        Assertions.assertThatThrownBy(() -> future.updateFuture(10001, newStart, null, BUSINESS_DATE, NOW))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("開始済み版や本日以前への未来版変更を拒否する")
    void rejectsNonFutureChanges() {
        // Given
        TaxRate previous = rate(800, FIRST_DAY, null);
        TaxRate today = rate(800, BUSINESS_DATE, null);
        TaxRate future = rate(100, CHANGE_DAY, null);

        // When・Then
        Assertions.assertThatThrownBy(() -> previous.updateFuture(100, CHANGE_DAY, null, BUSINESS_DATE, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> today.updateFuture(100, CHANGE_DAY, null, BUSINESS_DATE, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> future.updateFuture(100, BUSINESS_DATE, null, BUSINESS_DATE, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> future.updateFuture(100, FIRST_DAY, null, BUSINESS_DATE, NOW))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("閉鎖済み版・遡及終了・開始以前の終了を拒否する")
    void rejectsInvalidClosures() {
        // Given
        TaxRate open = rate(800, FIRST_DAY, null);
        TaxRate closed = rate(800, FIRST_DAY, CHANGE_DAY);
        TaxRate future = rate(100, CHANGE_DAY.plusDays(1), null);

        // When・Then
        Assertions.assertThatThrownBy(() -> open.closeForSuccessor(BUSINESS_DATE, BUSINESS_DATE, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> open.closeForSuccessor(BUSINESS_DATE.minusDays(1), BUSINESS_DATE, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> closed.closeForSuccessor(CHANGE_DAY.plusDays(1), BUSINESS_DATE, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> future.closeForSuccessor(CHANGE_DAY, BUSINESS_DATE, NOW))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("税率は0から10000bpsまでの整数")
    void validatesRateBounds() {
        // Given
        int maximum = 10000;

        // When・Then
        Assertions.assertThat(rate(0, FIRST_DAY, null).rateBps()).isZero();
        Assertions.assertThat(rate(maximum, FIRST_DAY, null).rateBps()).isEqualTo(maximum);
        Assertions.assertThatThrownBy(() -> rate(-1, FIRST_DAY, null))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> rate(maximum + 1, FIRST_DAY, null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("必須属性・版を復元時にも検証し既存税分類IDを保持する")
    void validatesRequiredState() {
        // Given
        UUID legacyRateId = UUID.fromString("11111111-1111-4111-8111-111111111111");

        // When・Then
        Assertions.assertThat(new TaxRate(legacyRateId, CLASSIFICATION_ID, SalesForm.DELIVERY,
                800, FIRST_DAY, null, 0, NOW).id()).isEqualTo(legacyRateId);
        Assertions.assertThat(rate(800, FIRST_DAY, null).taxClassificationId()).isEqualTo(CLASSIFICATION_ID);
        Assertions.assertThatThrownBy(() -> new TaxRate(null, CLASSIFICATION_ID, SalesForm.DELIVERY,
                800, FIRST_DAY, null, 0, NOW)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new TaxRate(RATE_ID, null, SalesForm.DELIVERY,
                800, FIRST_DAY, null, 0, NOW)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new TaxRate(RATE_ID, CLASSIFICATION_ID, null,
                800, FIRST_DAY, null, 0, NOW)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new TaxRate(RATE_ID, CLASSIFICATION_ID, SalesForm.DELIVERY,
                800, null, null, 0, NOW)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new TaxRate(RATE_ID, CLASSIFICATION_ID, SalesForm.DELIVERY,
                800, FIRST_DAY, null, -1, NOW)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new TaxRate(RATE_ID, CLASSIFICATION_ID, SalesForm.DELIVERY,
                800, FIRST_DAY, null, 0, null)).isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("版の加算が上限を超える更新・閉鎖は拒否する")
    void rejectsVersionOverflow() {
        // Given
        TaxRate future = new TaxRate(RATE_ID, CLASSIFICATION_ID, SalesForm.DELIVERY,
                100, CHANGE_DAY, null, Long.MAX_VALUE, NOW);

        // When・Then
        Assertions.assertThatThrownBy(() -> future.updateFuture(200, CHANGE_DAY, null, BUSINESS_DATE, NOW))
                .isInstanceOf(ArithmeticException.class);
        Assertions.assertThatThrownBy(() -> future.closeForSuccessor(CHANGE_DAY.plusDays(1), BUSINESS_DATE, NOW))
                .isInstanceOf(ArithmeticException.class);
    }

    private static TaxRate rate(int rateBps, LocalDate effectiveFrom, LocalDate effectiveTo) {
        return new TaxRate(RATE_ID, CLASSIFICATION_ID, SalesForm.DELIVERY,
                rateBps, effectiveFrom, effectiveTo, 0, NOW);
    }
}
