package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.shared.PointAmounts;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EarnRuleTest {
    private static final Instant START = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant END = Instant.parse("2027-02-01T00:00:00Z");
    private static final UUID RULE_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");

    @Test
    @DisplayName("適用期間は開始を含み終了を含まない")
    void evaluatesEffectivePeriod() {
        // Given
        EarnRule rule = rule(START, END);

        // When
        boolean before = rule.isEffectiveAt(START.minusNanos(1));
        boolean start = rule.isEffectiveAt(START);
        boolean last = rule.isEffectiveAt(END.minusNanos(1));
        boolean end = rule.isEffectiveAt(END);

        // Then
        Assertions.assertThat(before).isFalse();
        Assertions.assertThat(start).isTrue();
        Assertions.assertThat(last).isTrue();
        Assertions.assertThat(end).isFalse();
    }

    @Test
    @DisplayName("隣接する期間は重複せず終了未定の期間も重複を判定する")
    void detectsOverlappingPeriods() {
        // Given
        EarnRule first = rule(START, END);
        EarnRule next = rule(END, null);
        EarnRule overlapping = rule(END.minusNanos(1), null);

        // When
        boolean adjacent = first.overlaps(next);
        boolean overlap = first.overlaps(overlapping);
        boolean reverseOverlap = overlapping.overlaps(first);

        // Then
        Assertions.assertThat(adjacent).isFalse();
        Assertions.assertThat(overlap).isTrue();
        Assertions.assertThat(reverseOverlap).isTrue();
        Assertions.assertThat(next.isEffectiveAt(END.plusSeconds(1))).isTrue();
    }

    @Test
    @DisplayName("終了日時が開始日時以下の版を生成できない")
    void rejectsInvalidPeriod() {
        // Given
        Instant beforeStart = START.minusSeconds(1);

        // When
        Throwable equal = Assertions.catchThrowable(() -> rule(START, START));
        Throwable reversed = Assertions.catchThrowable(() -> rule(START, beforeStart));

        // Then
        Assertions.assertThat(equal).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(reversed).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("採用前の将来版のみ同一IDと版コードで改訂できる")
    void updatesFutureVersion() {
        // Given
        EarnRule rule = rule(START, END);
        Instant now = START.minusSeconds(1);

        // When
        EarnRule revised = rule.updateFuture(1, 200, 3, START.plusSeconds(1), null,
                "staff-2", "RATE_CHANGE", now);

        // Then
        Assertions.assertThat(revised.id()).isEqualTo(rule.id());
        Assertions.assertThat(revised.versionCode()).isEqualTo(rule.versionCode());
        Assertions.assertThat(revised.revision()).isEqualTo(2);
        Assertions.assertThat(revised.unitYen()).isEqualTo(200);
        Assertions.assertThat(revised.points()).isEqualTo(3);
        Assertions.assertThat(revised.effectiveFrom()).isEqualTo(START.plusSeconds(1));
        Assertions.assertThat(revised.effectiveTo()).isNull();
        Assertions.assertThat(revised.actorRef()).isEqualTo("staff-2");
        Assertions.assertThat(revised.reason()).isEqualTo("RATE_CHANGE");
        Assertions.assertThat(rule.revision()).isEqualTo(1);
        Assertions.assertThat(rule.unitYen()).isEqualTo(100);
    }

    @Test
    @DisplayName("採用開始済み、過去への改訂、古い版による改訂を拒否する")
    void rejectsInvalidFutureUpdate() {
        // Given
        EarnRule rule = rule(START, END);
        Instant beforeStart = START.minusSeconds(1);

        // When
        Throwable adopted = Assertions.catchThrowable(() -> rule.updateFuture(1, 200, 3, END,
                null, "staff", "CHANGE", START));
        Throwable retroactive = Assertions.catchThrowable(() -> rule.updateFuture(1, 200, 3,
                beforeStart, null, "staff", "CHANGE", beforeStart));
        Throwable stale = Assertions.catchThrowable(() -> rule.updateFuture(0, 200, 3, START,
                null, "staff", "CHANGE", beforeStart));

        // Then
        Assertions.assertThat(adopted).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(retroactive).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(stale).isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("付与単位・ポイント・改訂番号の契約範囲を検証する")
    void validatesNumericBounds() {
        // Given
        long tooLarge = PointAmounts.MAX + 1;

        // When
        EarnRule boundary = new EarnRule(RULE_ID, "v1", PointAmounts.MAX, PointAmounts.MAX, 0,
                START, null, "staff-1", "REGISTER");
        Throwable zeroUnit = Assertions.catchThrowable(() -> new EarnRule(RULE_ID, "v1", 0, 0, 1,
                START, null, "staff-1", "REGISTER"));
        Throwable negative = Assertions.catchThrowable(() -> new EarnRule(RULE_ID, "v1", 0, 100, -1,
                START, null, "staff-1", "REGISTER"));
        Throwable overflow = Assertions.catchThrowable(() -> new EarnRule(RULE_ID, "v1", 0, 100, tooLarge,
                START, null, "staff-1", "REGISTER"));
        Throwable excessiveUnit = Assertions.catchThrowable(() -> new EarnRule(RULE_ID, "v1", 0, tooLarge, 0,
                START, null, "staff-1", "REGISTER"));
        Throwable negativeRevision = Assertions.catchThrowable(() -> new EarnRule(RULE_ID, "v1", -1, 100, 0,
                START, null, "staff-1", "REGISTER"));
        Throwable excessiveRevision = Assertions.catchThrowable(() -> new EarnRule(RULE_ID, "v1", tooLarge, 100, 0,
                START, null, "staff-1", "REGISTER"));
        Throwable nextRevision = Assertions.catchThrowable(() -> boundary.updateFuture(PointAmounts.MAX, 100, 1,
                START, END, "staff-1", "REGISTER", START.minusNanos(1)));

        // Then
        Assertions.assertThat(boundary.points()).isZero();
        Assertions.assertThat(zeroUnit).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(negative).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(overflow).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(excessiveUnit).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(negativeRevision).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(excessiveRevision).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(nextRevision).isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("版コードと監査属性はUnicodeコードポイント制約を守る")
    void validatesUnicodeAndAuditFields() {
        // Given
        String supplementary = "😀".repeat(64);
        String unpaired = String.valueOf(Character.MIN_HIGH_SURROGATE);

        // When
        EarnRule valid = new EarnRule(RULE_ID, supplementary, 0, 100, 1, START, null,
                "staff-1", "REGISTER");
        Throwable tooLong = Assertions.catchThrowable(() -> new EarnRule(RULE_ID, supplementary + "x",
                0, 100, 1, START, null, "staff-1", "REGISTER"));
        Throwable missingActor = Assertions.catchThrowable(() -> new EarnRule(RULE_ID, "v1", 0, 100, 1,
                START, null, null, "REGISTER"));
        Throwable tooLongActor = Assertions.catchThrowable(() -> new EarnRule(RULE_ID, "v1", 0, 100, 1,
                START, null, "a".repeat(129), "REGISTER"));
        Throwable tooLongReason = Assertions.catchThrowable(() -> new EarnRule(RULE_ID, "v1", 0, 100, 1,
                START, null, "staff-1", "r".repeat(65)));
        Throwable emptyCode = Assertions.catchThrowable(() -> new EarnRule(RULE_ID, "", 0, 100, 1,
                START, null, "staff-1", "REGISTER"));
        Throwable malformedCode = Assertions.catchThrowable(() -> new EarnRule(RULE_ID, unpaired, 0, 100, 1,
                START, null, "staff-1", "REGISTER"));
        EarnRule exact = new EarnRule(RULE_ID, " v1 ", 0, 1, 0, START, null, "担当".repeat(64), "理由".repeat(32));
        Throwable invalidReason = Assertions.catchThrowable(() -> new EarnRule(RULE_ID, "v1", 0, 100, 1,
                START, null, "staff-1", "bad" + Character.toString(0) + "reason"));

        // Then
        Assertions.assertThat(valid.versionCode()).isEqualTo(supplementary);
        Assertions.assertThat(tooLong).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(missingActor).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(tooLongActor).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(tooLongReason).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(emptyCode).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(malformedCode).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(exact.versionCode()).isEqualTo(" v1 ");
        Assertions.assertThat(invalidReason).isInstanceOf(ConstraintViolationException.class);
    }

    private static EarnRule rule(Instant from, Instant to) {
        return new EarnRule(RULE_ID, "2027-v1", 1, 100, 1, from, to, "staff-1", "REGISTER");
    }
}
