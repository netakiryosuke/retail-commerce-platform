package com.netakiryosuke.inventory.domain.entity;

import com.netakiryosuke.inventory.domain.InventoryLimits;
import com.netakiryosuke.inventory.domain.valueobject.CheckoutId;
import com.netakiryosuke.inventory.domain.valueobject.InventoryAdjustmentKind;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationLine;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationState;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReturnLine;
import com.netakiryosuke.inventory.domain.valueobject.OrderId;
import com.netakiryosuke.inventory.domain.valueobject.ReleaseReason;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InventoryTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final SkuId SKU_ID = new SkuId(UUID.randomUUID());

    @Test
    @DisplayName("登録はゼロ残高で、入荷と棚差訂正は新しい不変の残高を生成する")
    void registersAndAdjustsStock() {
        // Given
        Instant receivedAt = NOW.plusSeconds(1);
        Instant correctedAt = NOW.plusSeconds(2);
        Instant increasedAt = NOW.plusSeconds(3);

        // When
        Inventory registered = Inventory.register(SKU_ID, NOW);
        Inventory received = registered.adjust(10, InventoryAdjustmentKind.RECEIPT, receivedAt);
        Inventory corrected = received.adjust(-3, InventoryAdjustmentKind.CORRECTION, correctedAt);
        Inventory increased = corrected.adjust(2, InventoryAdjustmentKind.CORRECTION, increasedAt);

        // Then
        Assertions.assertThat(registered.onHand()).isZero();
        Assertions.assertThat(registered.effectiveReserved()).isZero();
        Assertions.assertThat(registered.version()).isZero();
        Assertions.assertThat(registered.skuId()).isEqualTo(SKU_ID);
        Assertions.assertThat(registered.updatedAt()).isEqualTo(NOW);
        Assertions.assertThat(registered.evaluatedAt()).isEqualTo(NOW);
        Assertions.assertThat(received.skuId()).isEqualTo(SKU_ID);
        Assertions.assertThat(received.updatedAt()).isEqualTo(receivedAt);
        Assertions.assertThat(corrected.skuId()).isEqualTo(SKU_ID);
        Assertions.assertThat(corrected.updatedAt()).isEqualTo(correctedAt);
        Assertions.assertThat(increased.skuId()).isEqualTo(SKU_ID);
        Assertions.assertThat(increased.updatedAt()).isEqualTo(increasedAt);
        Assertions.assertThat(increased.evaluatedAt()).isEqualTo(NOW);
        Assertions.assertThat(increased.onHand()).isEqualTo(9);
        Assertions.assertThat(increased.version()).isEqualTo(3);
        Assertions.assertThat(received.onHand()).isEqualTo(10);
        Assertions.assertThat(corrected.onHand()).isEqualTo(7);
        Assertions.assertThat(corrected.version()).isEqualTo(2);
        Assertions.assertThat(corrected.available()).isEqualTo(7);
        Assertions.assertThat(registered.onHand()).isZero();
    }

    @Test
    @DisplayName("有効引当と同数まで減らせるが、有効引当を消費する調整は拒否する")
    void preservesEffectiveReservations() {
        // Given
        Inventory inventory = new Inventory(SKU_ID, 10, 7, 0, NOW, NOW);

        // When
        Inventory corrected = inventory.adjust(-3, InventoryAdjustmentKind.CORRECTION, NOW);

        // Then
        Assertions.assertThat(corrected.onHand()).isEqualTo(7);
        Assertions.assertThat(corrected.available()).isZero();
        Assertions.assertThatThrownBy(() -> inventory.adjust(-4, InventoryAdjustmentKind.CORRECTION, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, 1, 2, 0, NOW, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("生成・復元で負数、null、JSON安全整数上限超過を拒否する")
    void validatesBalanceBounds() {
        // Given
        long maximum = InventoryLimits.MAX_QUANTITY;

        // When・Then
        Assertions.assertThat(new Inventory(SKU_ID, maximum, maximum, maximum, NOW, NOW).available()).isZero();
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, -1, 0, 0, NOW, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, 1, -1, 0, NOW, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, maximum + 1, 0, 0, NOW, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, 1, 0, -1, NOW, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(null, 1, 0, 0, NOW, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new SkuId(null)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, 1, 0, 0, null, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new Inventory(SKU_ID, 1, 0, 0, NOW, null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new Inventory(SKU_ID, 1, null, 0, NOW, NOW));
    }

    @Test
    @DisplayName("調整種別・差分、在庫と版の上限を検証する")
    void validatesAdjustmentBounds() {
        // Given
        long maximum = InventoryLimits.MAX_QUANTITY;
        Inventory empty = Inventory.register(SKU_ID, NOW);
        Inventory full = new Inventory(SKU_ID, maximum, 0, 0, NOW, NOW);
        Inventory versionLimit = new Inventory(SKU_ID, 0, 0, maximum, NOW, NOW);

        // When・Then
        Assertions.assertThatThrownBy(() -> empty.adjust(0, InventoryAdjustmentKind.RECEIPT, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> empty.adjust(-1, InventoryAdjustmentKind.RECEIPT, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> empty.adjust(Long.MAX_VALUE, InventoryAdjustmentKind.CORRECTION, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> empty.adjust(Long.MIN_VALUE, InventoryAdjustmentKind.CORRECTION, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> empty.adjust(-1, InventoryAdjustmentKind.CORRECTION, NOW))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> full.adjust(1, InventoryAdjustmentKind.RECEIPT, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> versionLimit.adjust(1, InventoryAdjustmentKind.RECEIPT, NOW))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("復元時刻はマイクロ秒精度で保持し新規操作は評価時刻を確定する")
    void preservesTimestampPrecision() {
        // Given
        Instant exact = NOW.plusNanos(123_456_000);
        Instant subMicro = NOW.plusNanos(123_456_789);

        // When
        Inventory restored = new Inventory(SKU_ID, 3, 1, 4, exact, exact);
        Inventory registered = Inventory.register(SKU_ID, subMicro);
        Inventory adjusted = restored.adjust(1, InventoryAdjustmentKind.CORRECTION, subMicro);

        // Then
        Assertions.assertThat(restored.updatedAt()).isEqualTo(exact);
        Assertions.assertThat(registered.updatedAt()).isEqualTo(exact);
        Assertions.assertThat(registered.evaluatedAt()).isEqualTo(exact);
        Assertions.assertThat(adjusted.updatedAt()).isEqualTo(exact);
        Assertions.assertThat(adjusted.evaluatedAt()).isEqualTo(exact);
        Assertions.assertThat(adjusted.skuId()).isEqualTo(SKU_ID);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, 3, 1, 4, subMicro, exact))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new Inventory(SKU_ID, 3, 1, 4, exact, subMicro))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test
    @DisplayName("照会時の評価時刻は残高更新時刻と独立し同じ評価から販売可能数を返す")
    void retainsIndependentEvaluationTime() {
        // Given
        Instant evaluatedAt = NOW.plusSeconds(30);
        Instant adjustedAt = evaluatedAt.plusSeconds(1);

        // When
        Inventory snapshot = new Inventory(SKU_ID, 12, 5, 3, NOW, evaluatedAt);
        Inventory adjusted = snapshot.adjust(2, InventoryAdjustmentKind.RECEIPT, adjustedAt);

        // Then
        Assertions.assertThat(snapshot.updatedAt()).isEqualTo(NOW);
        Assertions.assertThat(snapshot.evaluatedAt()).isEqualTo(evaluatedAt);
        Assertions.assertThat(snapshot.available()).isEqualTo(7);
        Assertions.assertThat(snapshot.version()).isEqualTo(3);
        Assertions.assertThat(adjusted.updatedAt()).isEqualTo(adjustedAt);
        Assertions.assertThat(adjusted.evaluatedAt()).isEqualTo(evaluatedAt);
        Assertions.assertThat(adjusted.available()).isEqualTo(9);
    }

    @Test
    @DisplayName("未評価の保存残高では引当数・販売可能数・在庫調整を使用できない")
    void rejectsUseOfUnevaluatedInventory() {
        // Given
        Inventory raw = new Inventory(SKU_ID, 10, 3, NOW);

        // When・Then
        Assertions.assertThat(raw.skuId()).isEqualTo(SKU_ID);
        Assertions.assertThat(raw.onHand()).isEqualTo(10);
        Assertions.assertThat(raw.updatedAt()).isEqualTo(NOW);
        Assertions.assertThat(raw.version()).isEqualTo(3);
        Assertions.assertThat(raw.evaluatedAt()).isNull();
        Assertions.assertThatIllegalStateException().isThrownBy(raw::effectiveReserved);
        Assertions.assertThatIllegalStateException().isThrownBy(raw::available);
        Assertions.assertThatIllegalStateException().isThrownBy(raw::availability);
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                raw.adjust(1, InventoryAdjustmentKind.RECEIPT, NOW));
        Assertions.assertThat(raw.evaluate(List.of(), NOW).effectiveReserved()).isZero();
    }

    @Test
    @DisplayName("有効HELDと正式引当の対象SKUだけを同一時刻で集計し元の保存残高を変えない")
    void evaluatesMatchingReservationLines() {
        // Given
        SkuId otherSkuId = new SkuId(UUID.randomUUID());
        Instant expiry = NOW.plusSeconds(900);
        Inventory raw = new Inventory(SKU_ID, 12, 4, NOW);
        InventoryReservation held = reservation(InventoryReservationState.HELD,
                List.of(new InventoryReservationLine(SKU_ID, 2), new InventoryReservationLine(otherSkuId, 100)),
                expiry);
        InventoryReservation committed = reservation(InventoryReservationState.COMMITTED,
                List.of(new InventoryReservationLine(SKU_ID, 3)), expiry);
        InventoryReservation extended = reservation(InventoryReservationState.HELD,
                List.of(new InventoryReservationLine(SKU_ID, 1)), NOW.plusSeconds(1200));
        InventoryReservation expired = reservation(InventoryReservationState.EXPIRED,
                List.of(new InventoryReservationLine(SKU_ID, 10)), expiry);
        InventoryReservation released = reservation(InventoryReservationState.RELEASED,
                List.of(new InventoryReservationLine(SKU_ID, 10)), expiry);
        InventoryReservation shipped = reservation(InventoryReservationState.SHIPPED,
                List.of(new InventoryReservationLine(SKU_ID, 10)), expiry);
        InventoryReservation unrelated = reservation(InventoryReservationState.COMMITTED,
                List.of(new InventoryReservationLine(otherSkuId, 100)), expiry);
        List<InventoryReservation> reservations = List.of(held, committed, extended, expired, released, shipped, unrelated);

        // When
        Inventory before = raw.evaluate(reservations, expiry.minusNanos(1000));
        Inventory boundary = before.evaluate(reservations, expiry);

        // Then
        Assertions.assertThat(before.effectiveReserved()).isEqualTo(6);
        Assertions.assertThat(before.available()).isEqualTo(6);
        Assertions.assertThat(boundary.effectiveReserved()).isEqualTo(4);
        Assertions.assertThat(boundary.available()).isEqualTo(8);
        Assertions.assertThat(boundary.availability().available()).isEqualTo(8);
        Assertions.assertThat(boundary.availability().evaluatedAt()).isEqualTo(expiry);
        Assertions.assertThat(boundary.skuId()).isEqualTo(SKU_ID);
        Assertions.assertThat(boundary.onHand()).isEqualTo(12);
        Assertions.assertThat(boundary.version()).isEqualTo(4);
        Assertions.assertThat(boundary.updatedAt()).isEqualTo(NOW);
        Assertions.assertThat(boundary.evaluatedAt()).isEqualTo(expiry);
        Assertions.assertThat(raw.evaluatedAt()).isNull();
        Assertions.assertThatIllegalStateException().isThrownBy(raw::effectiveReserved);
        Assertions.assertThat(held.state()).isEqualTo(InventoryReservationState.HELD);
        Assertions.assertThat(held.evaluatedAt()).isNull();
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                boundary.adjust(-9, InventoryAdjustmentKind.CORRECTION, expiry));
        Assertions.assertThat(boundary.adjust(-8, InventoryAdjustmentKind.CORRECTION, expiry).available()).isZero();
    }

    @Test
    @DisplayName("引当重複・欠損・残高超過・評価時刻不整合をゼロや正常値に偽装しない")
    void rejectsInconsistentReservationEvaluation() {
        // Given
        Inventory raw = new Inventory(SKU_ID, 5, 0, NOW);
        InventoryReservation held = reservation(InventoryReservationState.HELD,
                List.of(new InventoryReservationLine(SKU_ID, 4)), NOW.plusSeconds(900));
        InventoryReservation committed = reservation(InventoryReservationState.COMMITTED,
                List.of(new InventoryReservationLine(SKU_ID, 2)), NOW.plusSeconds(900));
        Inventory evaluated = raw.evaluate(List.of(held), NOW.plusSeconds(1));

        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> raw.evaluate(List.of(held, held), NOW));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> raw.evaluate(Arrays.asList(held, null), NOW));
        Assertions.assertThatNullPointerException().isThrownBy(() -> raw.evaluate(null, NOW));
        Assertions.assertThatNullPointerException().isThrownBy(() -> raw.evaluate(List.of(), null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> raw.evaluate(List.of(held, committed), NOW));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> raw.evaluate(List.of(held), NOW.minusNanos(1000)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> raw.evaluate(List.of(), NOW.plusNanos(1)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> evaluated.evaluate(List.of(held), NOW));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                raw.evaluate(List.of(held.evaluate(NOW.plusSeconds(1))), NOW));
    }

    @Test
    @DisplayName("多数の実引当を正確に集計し安全整数上限を超過する合計を拒否する")
    void sumsManyReservationsAndBounds() {
        // Given
        long maximum = InventoryLimits.MAX_QUANTITY;
        Inventory raw = new Inventory(SKU_ID, maximum, 0, NOW);
        List<InventoryReservation> many = IntStream.range(0, 1000)
                .mapToObj(index -> reservation(InventoryReservationState.HELD,
                        List.of(new InventoryReservationLine(SKU_ID, 2)), NOW.plusSeconds(900))).toList();
        InventoryReservation maximumHold = reservation(InventoryReservationState.COMMITTED,
                List.of(new InventoryReservationLine(SKU_ID, maximum)), NOW.plusSeconds(900));
        List<InventoryReservation> overflowing = IntStream.range(0, 1025)
                .mapToObj(index -> reservation(InventoryReservationState.COMMITTED,
                        List.of(new InventoryReservationLine(SKU_ID, maximum)), NOW.plusSeconds(900))).toList();

        // When
        Inventory evaluated = raw.evaluate(many, NOW);

        // Then
        Assertions.assertThat(evaluated.effectiveReserved()).isEqualTo(2000);
        Assertions.assertThat(evaluated.available()).isEqualTo(maximum - 2000);
        Assertions.assertThat(raw.evaluate(List.of(maximumHold), NOW).effectiveReserved()).isEqualTo(maximum);
        Assertions.assertThatThrownBy(() -> raw.evaluate(List.of(maximumHold, many.getFirst()), NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> raw.evaluate(overflowing, NOW))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    @DisplayName("返品入庫は有効引当を変更せず再販可数量を販売可能在庫へ戻す")
    void receivesReturnWithoutChangingReservations() {
        // Given
        Inventory inventory = new Inventory(SKU_ID, 10, 7, 4, NOW, NOW);
        Instant receivedAt = NOW.plusSeconds(1);

        // When
        Inventory received = inventory.receiveReturn(new InventoryReturnLine(SKU_ID, 2), receivedAt);

        // Then
        Assertions.assertThat(received.skuId()).isEqualTo(SKU_ID);
        Assertions.assertThat(received.onHand()).isEqualTo(12);
        Assertions.assertThat(received.effectiveReserved()).isEqualTo(7);
        Assertions.assertThat(received.available()).isEqualTo(5);
        Assertions.assertThat(received.version()).isEqualTo(5);
        Assertions.assertThat(received.updatedAt()).isEqualTo(receivedAt);
        Assertions.assertThat(received.evaluatedAt()).isEqualTo(NOW);
        Assertions.assertThat(inventory.onHand()).isEqualTo(10);
    }

    @Test
    @DisplayName("返品入庫は別SKU・未評価残高・数量と版の安全整数上限超過を拒否する")
    void rejectsInvalidReturnBalanceUpdate() {
        // Given
        long maximum = InventoryLimits.MAX_QUANTITY;
        Inventory full = new Inventory(SKU_ID, maximum, 0, 0, NOW, NOW);
        Inventory versionLimit = new Inventory(SKU_ID, 0, 0, maximum, NOW, NOW);
        Inventory unevaluated = new Inventory(SKU_ID, 0, 0, NOW);
        InventoryReturnLine line = new InventoryReturnLine(SKU_ID, 1);
        InventoryReturnLine otherLine = new InventoryReturnLine(new SkuId(UUID.randomUUID()), 1);

        // When・Then
        Assertions.assertThatThrownBy(() -> full.receiveReturn(line, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> versionLimit.receiveReturn(line, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatIllegalStateException().isThrownBy(() -> unevaluated.receiveReturn(line, NOW));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> full.receiveReturn(otherLine, NOW));
    }

    private InventoryReservation reservation(InventoryReservationState state, List<InventoryReservationLine> lines,
            Instant expiresAt) {
        OrderId orderId = state == InventoryReservationState.COMMITTED || state == InventoryReservationState.SHIPPED
                ? new OrderId(UUID.randomUUID()) : null;
        ReleaseReason releaseReason = state == InventoryReservationState.RELEASED
                ? ReleaseReason.PRE_ORDER_COMPENSATION : null;
        return new InventoryReservation(new ReservationId(UUID.randomUUID()), new CheckoutId(UUID.randomUUID()),
                orderId, state, lines, NOW, expiresAt, 3, releaseReason);
    }
}
