package com.netakiryosuke.inventory.domain.entity;

import com.netakiryosuke.inventory.domain.InventoryLimits;
import com.netakiryosuke.inventory.domain.valueobject.CheckoutId;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationLine;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationState;
import com.netakiryosuke.inventory.domain.valueobject.OrderId;
import com.netakiryosuke.inventory.domain.valueobject.ReleaseReason;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InventoryReservationTest {
    private static final Instant CREATED_AT = Instant.parse("2027-01-01T00:00:00.123456Z");
    private static final Instant EXPIRES_AT = CREATED_AT.plusSeconds(900);
    private static final long MAX = InventoryLimits.MAX_QUANTITY;
    private final ReservationId reservationId = new ReservationId(UUID.randomUUID());
    private final CheckoutId checkoutId = new CheckoutId(UUID.randomUUID());
    private final OrderId orderId = new OrderId(UUID.randomUUID());
    private final InventoryReservationLine line = new InventoryReservationLine(new SkuId(UUID.randomUUID()), 3);
    private final List<InventoryReservationLine> lines = List.of(line);

    @Test
    @DisplayName("引当の識別子・明細・時刻・版を同じ保存状態として保持し明細を不変にする")
    void retainsSnapshot() {
        // Given
        List<InventoryReservationLine> source = new ArrayList<>(lines);

        // When
        InventoryReservation held = new InventoryReservation(reservationId, checkoutId, null,
                InventoryReservationState.HELD, source, CREATED_AT, EXPIRES_AT, 1, null);
        source.clear();

        // Then
        Assertions.assertThat(held.id()).isEqualTo(reservationId);
        Assertions.assertThat(held.checkoutId()).isEqualTo(checkoutId);
        Assertions.assertThat(held.orderId()).isNull();
        Assertions.assertThat(held.state()).isEqualTo(InventoryReservationState.HELD);
        Assertions.assertThat(held.lines()).containsExactly(line);
        Assertions.assertThat(held.createdAt()).isEqualTo(CREATED_AT);
        Assertions.assertThat(held.expiresAt()).isEqualTo(EXPIRES_AT);
        Assertions.assertThat(held.evaluatedAt()).isNull();
        Assertions.assertThat(held.version()).isEqualTo(1);
        Assertions.assertThat(held.releaseReason()).isNull();
        Assertions.assertThatThrownBy(held.lines()::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("HELDは期限の直前まで在庫を確保し、期限到来時は保存状態や版を変えずEXPIRED評価する")
    void evaluatesExpiryWithoutMutation() {
        // Given
        InventoryReservation raw = new InventoryReservation(reservationId, checkoutId, null,
                InventoryReservationState.HELD, lines, CREATED_AT, EXPIRES_AT, 1, null);

        // When
        InventoryReservation before = raw.evaluate(EXPIRES_AT.minusNanos(1000));
        InventoryReservation boundary = before.evaluate(EXPIRES_AT);
        InventoryReservation after = boundary.evaluate(EXPIRES_AT.plusNanos(1000));

        // Then
        Assertions.assertThat(before.evaluatedState()).isEqualTo(InventoryReservationState.HELD);
        Assertions.assertThat(before.holdsStock()).isTrue();
        Assertions.assertThat(boundary.evaluatedState()).isEqualTo(InventoryReservationState.EXPIRED);
        Assertions.assertThat(boundary.holdsStock()).isFalse();
        Assertions.assertThat(after.evaluatedState()).isEqualTo(InventoryReservationState.EXPIRED);
        Assertions.assertThat(after.holdsStock()).isFalse();
        Assertions.assertThat(boundary.state()).isEqualTo(InventoryReservationState.EXPIRED);
        Assertions.assertThat(boundary.version()).isEqualTo(1);
        Assertions.assertThat(boundary.evaluatedAt()).isEqualTo(EXPIRES_AT);
        Assertions.assertThat(boundary.id()).isEqualTo(raw.id());
        Assertions.assertThat(boundary.checkoutId()).isEqualTo(raw.checkoutId());
        Assertions.assertThat(boundary.lines()).containsExactlyElementsOf(raw.lines());
        Assertions.assertThat(boundary.createdAt()).isEqualTo(raw.createdAt());
        Assertions.assertThat(boundary.expiresAt()).isEqualTo(raw.expiresAt());
        Assertions.assertThat(boundary.orderId()).isNull();
        Assertions.assertThat(boundary.releaseReason()).isNull();
        Assertions.assertThat(raw.state()).isEqualTo(InventoryReservationState.HELD);
        Assertions.assertThat(raw.evaluatedAt()).isNull();
        Assertions.assertThat(raw.version()).isEqualTo(1);
        Assertions.assertThat(before.state()).isEqualTo(InventoryReservationState.HELD);
        Assertions.assertThat(before.evaluatedAt()).isEqualTo(EXPIRES_AT.minusNanos(1000));
        Assertions.assertThat(after).isNotSameAs(boundary);
        Assertions.assertThat(after.state()).isEqualTo(InventoryReservationState.EXPIRED);
        Assertions.assertThat(after.evaluatedAt()).isEqualTo(EXPIRES_AT.plusNanos(1000));
    }

    @Test
    @DisplayName("正式引当は一時期限を過ぎても在庫を確保し、解除・出荷・失効済みの状態では確保しない")
    void evaluatesTerminalAndCommittedStates() {
        // Given
        Instant later = EXPIRES_AT.plusSeconds(1);
        InventoryReservation committed = reservation(InventoryReservationState.COMMITTED, orderId, null, later);
        InventoryReservation shipped = reservation(InventoryReservationState.SHIPPED, orderId, null, later);
        InventoryReservation expired = reservation(InventoryReservationState.EXPIRED, null, null, later);
        InventoryReservation released = reservation(InventoryReservationState.RELEASED, orderId,
                ReleaseReason.ORDER_CANCELLED, later);

        // When
        // Then
        Assertions.assertThat(committed.evaluatedState()).isEqualTo(InventoryReservationState.COMMITTED);
        Assertions.assertThat(committed.holdsStock()).isTrue();
        Assertions.assertThat(shipped.evaluatedState()).isEqualTo(InventoryReservationState.SHIPPED);
        Assertions.assertThat(shipped.holdsStock()).isFalse();
        Assertions.assertThat(released.evaluatedState()).isEqualTo(InventoryReservationState.RELEASED);
        Assertions.assertThat(released.holdsStock()).isFalse();
        Assertions.assertThat(expired.holdsStock()).isFalse();
    }

    @Test
    @DisplayName("決済開始に残り5分以上あれば期限と版を変更しない")
    void retainsHoldWithSufficientPaymentTime() {
        // Given
        InventoryReservation sufficient = held(EXPIRES_AT.minusSeconds(300).minusNanos(1000));
        InventoryReservation exact = snapshot(lines, EXPIRES_AT, EXPIRES_AT.minusSeconds(300), MAX);

        // When
        InventoryReservation unchanged = sufficient.extend();

        // Then
        Assertions.assertThat(unchanged).isSameAs(sufficient);
        Assertions.assertThat(exact.extend()).isSameAs(exact);
    }

    @Test
    @DisplayName("残り5分未満の有効HELDを評価時刻から5分まで延ばし、明細や初回確保時刻を保持する")
    void extendsEffectiveHoldForPayment() {
        // Given
        InventoryReservation held = held(EXPIRES_AT.minusSeconds(300).plusNanos(1000));

        // When
        InventoryReservation extended = held.extend();

        // Then
        Assertions.assertThat(extended.expiresAt()).isEqualTo(held.evaluatedAt().plusSeconds(300));
        Assertions.assertThat(extended.id()).isEqualTo(held.id());
        Assertions.assertThat(extended.checkoutId()).isEqualTo(held.checkoutId());
        Assertions.assertThat(extended.orderId()).isNull();
        Assertions.assertThat(extended.state()).isEqualTo(InventoryReservationState.HELD);
        Assertions.assertThat(extended.holdsStock()).isTrue();
        Assertions.assertThat(extended.lines()).containsExactlyElementsOf(held.lines());
        Assertions.assertThat(extended.createdAt()).isEqualTo(held.createdAt());
        Assertions.assertThat(extended.evaluatedAt()).isEqualTo(held.evaluatedAt());
        Assertions.assertThat(extended.version()).isEqualTo(held.version() + 1);
        Assertions.assertThat(extended.releaseReason()).isNull();
        Assertions.assertThat(held.expiresAt()).isEqualTo(EXPIRES_AT);
        Assertions.assertThat(held.version()).isEqualTo(1);
    }

    @Test
    @DisplayName("初回確保から20分ちょうどまで許可し、5分確保できない場合は期限を一切変更しない")
    void enforcesMaximumHoldOnExtension() {
        // Given
        Instant maximumExpiry = CREATED_AT.plusSeconds(1200);
        InventoryReservation eligible = snapshot(lines, EXPIRES_AT.plusSeconds(60), EXPIRES_AT, 1);
        InventoryReservation insufficient = snapshot(lines, maximumExpiry, EXPIRES_AT.plusNanos(1000), 2);

        // When
        InventoryReservation extended = eligible.extend();

        // Then
        Assertions.assertThat(extended.expiresAt()).isEqualTo(maximumExpiry);
        Assertions.assertThat(extended.version()).isEqualTo(2);
        Assertions.assertThatIllegalStateException().isThrownBy(insufficient::extend);
        Assertions.assertThat(insufficient.expiresAt()).isEqualTo(maximumExpiry);
        Assertions.assertThat(insufficient.version()).isEqualTo(2);
    }

    @Test
    @DisplayName("期限到来のHELDと他の全状態からの期限延長を拒否する")
    void rejectsInvalidExtension() {
        // Given
        InventoryReservation committed = reservation(InventoryReservationState.COMMITTED, orderId, null, CREATED_AT);
        InventoryReservation expired = reservation(InventoryReservationState.EXPIRED, null, null, EXPIRES_AT);
        InventoryReservation released = reservation(InventoryReservationState.RELEASED, null,
                ReleaseReason.PRE_ORDER_COMPENSATION, CREATED_AT);
        InventoryReservation shipped = reservation(InventoryReservationState.SHIPPED, orderId, null, CREATED_AT);

        // When・Then
        Assertions.assertThatIllegalStateException().isThrownBy(held(EXPIRES_AT)::extend);
        Assertions.assertThatIllegalStateException().isThrownBy(held(EXPIRES_AT.plusNanos(1000))::extend);
        Assertions.assertThatIllegalStateException().isThrownBy(committed::extend);
        Assertions.assertThatIllegalStateException().isThrownBy(expired::extend);
        Assertions.assertThatIllegalStateException().isThrownBy(released::extend);
        Assertions.assertThatIllegalStateException().isThrownBy(shipped::extend);
    }

    @Test
    @DisplayName("期限延長でも在庫予約版の安全整数上限を超えない")
    void rejectsExtensionVersionOverflow() {
        // Given
        InventoryReservation held = snapshot(lines, EXPIRES_AT, EXPIRES_AT.minusNanos(1000), MAX);

        // When・Then
        Assertions.assertThatThrownBy(held::extend).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(held.version()).isEqualTo(MAX);
        Assertions.assertThat(held.expiresAt()).isEqualTo(EXPIRES_AT);
    }

    @Test
    @DisplayName("有効HELDから同一評価時刻で正式引当し候補注文IDを固定、元引当を変更しない")
    void commitsEffectiveHold() {
        // Given
        InventoryReservation held = held(EXPIRES_AT.minusNanos(1000));

        // When
        InventoryReservation committed = held.commit(orderId);

        // Then
        Assertions.assertThat(committed.state()).isEqualTo(InventoryReservationState.COMMITTED);
        Assertions.assertThat(committed.id()).isEqualTo(held.id());
        Assertions.assertThat(committed.checkoutId()).isEqualTo(held.checkoutId());
        Assertions.assertThat(committed.orderId()).isEqualTo(orderId);
        Assertions.assertThat(committed.lines()).containsExactlyElementsOf(held.lines());
        Assertions.assertThat(committed.createdAt()).isEqualTo(held.createdAt());
        Assertions.assertThat(committed.expiresAt()).isEqualTo(held.expiresAt());
        Assertions.assertThat(committed.evaluatedAt()).isEqualTo(held.evaluatedAt());
        Assertions.assertThat(committed.version()).isEqualTo(held.version() + 1);
        Assertions.assertThat(held.state()).isEqualTo(InventoryReservationState.HELD);
        Assertions.assertThat(held.orderId()).isNull();
    }

    @Test
    @DisplayName("期限到来またはHELD以外からの正式引当を拒否し、確定済み候補注文IDを書き換えない")
    void rejectsInvalidCommit() {
        // Given
        InventoryReservation committed = reservation(InventoryReservationState.COMMITTED, orderId, null, CREATED_AT);
        InventoryReservation expired = reservation(InventoryReservationState.EXPIRED, null, null, EXPIRES_AT);
        InventoryReservation released = reservation(InventoryReservationState.RELEASED, null,
                ReleaseReason.PRE_ORDER_COMPENSATION, CREATED_AT);
        InventoryReservation shipped = reservation(InventoryReservationState.SHIPPED, orderId, null, CREATED_AT);

        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> held(EXPIRES_AT).commit(orderId));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> committed.commit(new OrderId(UUID.randomUUID())));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> expired.commit(orderId));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> released.commit(orderId));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> shipped.commit(orderId));
        Assertions.assertThatNullPointerException().isThrownBy(() -> held(CREATED_AT).commit(null));
    }

    @Test
    @DisplayName("正式引当は一時期限を過ぎても固定注文IDで全明細の出荷状態へ遷移し版を増やす")
    void shipsCommittedReservation() {
        // Given
        InventoryReservation committed = reservation(InventoryReservationState.COMMITTED, orderId, null,
                EXPIRES_AT.plusNanos(1000));

        // When
        InventoryReservation shipped = committed.ship(orderId);

        // Then
        Assertions.assertThat(shipped.state()).isEqualTo(InventoryReservationState.SHIPPED);
        Assertions.assertThat(shipped.evaluatedState()).isEqualTo(InventoryReservationState.SHIPPED);
        Assertions.assertThat(shipped.holdsStock()).isFalse();
        Assertions.assertThat(shipped.id()).isEqualTo(committed.id());
        Assertions.assertThat(shipped.checkoutId()).isEqualTo(committed.checkoutId());
        Assertions.assertThat(shipped.orderId()).isEqualTo(committed.orderId());
        Assertions.assertThat(shipped.lines()).containsExactlyElementsOf(committed.lines());
        Assertions.assertThat(shipped.createdAt()).isEqualTo(committed.createdAt());
        Assertions.assertThat(shipped.expiresAt()).isEqualTo(committed.expiresAt());
        Assertions.assertThat(shipped.evaluatedAt()).isEqualTo(committed.evaluatedAt());
        Assertions.assertThat(shipped.version()).isEqualTo(committed.version() + 1);
        Assertions.assertThat(shipped.releaseReason()).isNull();
        Assertions.assertThat(committed.state()).isEqualTo(InventoryReservationState.COMMITTED);
        Assertions.assertThat(committed.holdsStock()).isTrue();
    }

    @Test
    @DisplayName("正式引当以外・異なる注文ID・注文IDなしでは出荷状態に遷移しない")
    void rejectsInvalidShipmentTransition() {
        // Given
        InventoryReservation committed = reservation(InventoryReservationState.COMMITTED, orderId, null, CREATED_AT);
        InventoryReservation expired = reservation(InventoryReservationState.EXPIRED, null, null, EXPIRES_AT);
        InventoryReservation released = reservation(InventoryReservationState.RELEASED, orderId,
                ReleaseReason.ORDER_CANCELLED, CREATED_AT);
        InventoryReservation shipped = reservation(InventoryReservationState.SHIPPED, orderId, null, CREATED_AT);

        // When・Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> held(CREATED_AT).ship(orderId));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> held(EXPIRES_AT).ship(orderId));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> expired.ship(orderId));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> released.ship(orderId));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> shipped.ship(orderId));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> committed.ship(new OrderId(UUID.randomUUID())));
        Assertions.assertThatNullPointerException().isThrownBy(() -> committed.ship(null));
        Assertions.assertThat(committed.orderId()).isEqualTo(orderId);
        Assertions.assertThat(committed.version()).isEqualTo(1);
        Assertions.assertThat(committed.state()).isEqualTo(InventoryReservationState.COMMITTED);
    }

    @Test
    @DisplayName("出荷遷移でも在庫予約版の安全整数上限を超えない")
    void rejectsShipmentVersionOverflow() {
        // Given
        InventoryReservation committed = new InventoryReservation(reservationId, checkoutId, orderId,
                InventoryReservationState.COMMITTED, lines, CREATED_AT, EXPIRES_AT, CREATED_AT, MAX, null);

        // When・Then
        Assertions.assertThatThrownBy(() -> committed.ship(orderId))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(committed.version()).isEqualTo(MAX);
        Assertions.assertThat(committed.state()).isEqualTo(InventoryReservationState.COMMITTED);
    }

    @Test
    @DisplayName("解除理由・注文IDは状態と相関し、未成立補償では正式引当前後の保存形を許容する")
    void validatesStateSpecificFields() {
        // Given
        // When
        // Then
        Assertions.assertThatCode(() -> reservation(InventoryReservationState.RELEASED, null,
                ReleaseReason.PRE_ORDER_COMPENSATION, CREATED_AT)).doesNotThrowAnyException();
        Assertions.assertThatCode(() -> reservation(InventoryReservationState.RELEASED, orderId,
                ReleaseReason.PRE_ORDER_COMPENSATION, CREATED_AT)).doesNotThrowAnyException();
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                reservation(InventoryReservationState.HELD, orderId, null, CREATED_AT));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                reservation(InventoryReservationState.EXPIRED, orderId, null, EXPIRES_AT));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                reservation(InventoryReservationState.COMMITTED, null, null, CREATED_AT));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                reservation(InventoryReservationState.SHIPPED, null, null, CREATED_AT));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                reservation(InventoryReservationState.RELEASED, orderId, null, CREATED_AT));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                reservation(InventoryReservationState.RELEASED, null, ReleaseReason.ORDER_CANCELLED, CREATED_AT));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                reservation(InventoryReservationState.HELD, null, ReleaseReason.PRE_ORDER_COMPENSATION, CREATED_AT));
    }

    @Test
    @DisplayName("明細件数・SKU一意性・必須値・安全整数版の制約を復元時にも保証する")
    void validatesSnapshotFields() {
        // Given
        List<InventoryReservationLine> maximum = IntStream.range(0, 100)
                .mapToObj(index -> new InventoryReservationLine(new SkuId(UUID.randomUUID()), 1)).toList();
        List<InventoryReservationLine> tooMany = IntStream.range(0, 101)
                .mapToObj(index -> new InventoryReservationLine(new SkuId(UUID.randomUUID()), 1)).toList();

        // When
        // Then
        Assertions.assertThat(snapshot(maximum, EXPIRES_AT, CREATED_AT, MAX).lines()).hasSize(100);
        Assertions.assertThatThrownBy(() -> snapshot(List.of(), EXPIRES_AT, CREATED_AT, 0))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> snapshot(tooMany, EXPIRES_AT, CREATED_AT, 0))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> snapshot(null, EXPIRES_AT, CREATED_AT, 0))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> snapshot(Arrays.asList(line, null), EXPIRES_AT, CREATED_AT, 0))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                snapshot(List.of(line, line), EXPIRES_AT, CREATED_AT, 0));
        Assertions.assertThatThrownBy(() -> snapshot(lines, EXPIRES_AT, CREATED_AT, -1))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> snapshot(lines, EXPIRES_AT, CREATED_AT, MAX + 1))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> snapshot(lines, EXPIRES_AT, CREATED_AT, MAX).commit(orderId))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryReservation(null, checkoutId, null, InventoryReservationState.HELD,
                lines, CREATED_AT, EXPIRES_AT, CREATED_AT, 0, null)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryReservation(reservationId, null, null, InventoryReservationState.HELD,
                lines, CREATED_AT, EXPIRES_AT, CREATED_AT, 0, null)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new InventoryReservation(reservationId, checkoutId, null, null,
                lines, CREATED_AT, EXPIRES_AT, CREATED_AT, 0, null)).isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("初回確保時刻から20分を超える期限・逆転期間・マイクロ秒超精度を拒否する")
    void validatesExpiryBoundaries() {
        // Given
        Instant limit = CREATED_AT.plusSeconds(1200);

        // When
        // Then
        Assertions.assertThat(snapshot(lines, limit, CREATED_AT, 0).expiresAt()).isEqualTo(limit);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                snapshot(lines, limit.plusNanos(1000), CREATED_AT, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                snapshot(lines, CREATED_AT.minusNanos(1000), CREATED_AT, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                snapshot(lines, EXPIRES_AT.plusNanos(1), CREATED_AT, 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                snapshot(lines, EXPIRES_AT, CREATED_AT.plusNanos(1), 0));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new InventoryReservation(reservationId, checkoutId, null, InventoryReservationState.HELD, lines,
                        CREATED_AT.plusNanos(1), EXPIRES_AT, CREATED_AT, 0, null));
        Assertions.assertThatThrownBy(() -> snapshot(lines, null, CREATED_AT, 0))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatNullPointerException().isThrownBy(() -> snapshot(lines, EXPIRES_AT, null, 0));
    }

    @Test
    @DisplayName("作成前の評価を拒否し、作成時刻ちょうどの評価から正式引当できる")
    void validatesEvaluationTimeCausality() {
        // Given
        Instant beforeCreation = CREATED_AT.minusNanos(1000);

        // When
        InventoryReservation committed = held(CREATED_AT).commit(orderId);

        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> held(beforeCreation));
        Assertions.assertThat(committed.state()).isEqualTo(InventoryReservationState.COMMITTED);
        Assertions.assertThat(committed.evaluatedAt()).isEqualTo(CREATED_AT);
    }

    @Test
    @DisplayName("未評価の保存状態では現在の在庫確保判断と業務遷移を行えない")
    void rejectsUnevaluatedBusinessOperations() {
        // Given
        InventoryReservation raw = new InventoryReservation(reservationId, checkoutId, null,
                InventoryReservationState.HELD, lines, CREATED_AT, EXPIRES_AT, 1, null);
        InventoryReservation committed = new InventoryReservation(reservationId, checkoutId, orderId,
                InventoryReservationState.COMMITTED, lines, CREATED_AT, EXPIRES_AT, 2, null);

        // When・Then
        Assertions.assertThat(raw.evaluatedAt()).isNull();
        Assertions.assertThatIllegalStateException().isThrownBy(raw::evaluatedState);
        Assertions.assertThatIllegalStateException().isThrownBy(raw::holdsStock);
        Assertions.assertThatIllegalStateException().isThrownBy(raw::extend);
        Assertions.assertThatIllegalStateException().isThrownBy(() -> raw.commit(orderId));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> committed.ship(orderId));
        Assertions.assertThat(raw.evaluate(CREATED_AT).holdsStock()).isTrue();
    }

    @Test
    @DisplayName("評価済み時刻を逆行させず失効状態を復活させず、期限到来後のHELD直接構築を拒否する")
    void rejectsStaleEvaluations() {
        // Given
        InventoryReservation evaluated = held(EXPIRES_AT);
        InventoryReservation persistedExpired = new InventoryReservation(reservationId, checkoutId, null,
                InventoryReservationState.EXPIRED, lines, CREATED_AT, EXPIRES_AT, 2, null);

        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                evaluated.evaluate(EXPIRES_AT.minusNanos(1000)));
        Assertions.assertThat(evaluated.evaluate(EXPIRES_AT).state()).isEqualTo(InventoryReservationState.EXPIRED);
        Assertions.assertThat(persistedExpired.evaluate(EXPIRES_AT.plusNanos(1000)).state())
                .isEqualTo(InventoryReservationState.EXPIRED);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new InventoryReservation(reservationId, checkoutId, null, InventoryReservationState.HELD,
                        lines, CREATED_AT, EXPIRES_AT, EXPIRES_AT, 1, null));
    }

    @Test
    @DisplayName("評価済み予約が対象SKUの有効引当数を返し未評価状態では判定しない")
    void resolvesEffectiveQuantityForSku() {
        // Given
        SkuId otherSkuId = new SkuId(UUID.randomUUID());
        InventoryReservation raw = new InventoryReservation(reservationId, checkoutId, null,
                InventoryReservationState.HELD, lines, CREATED_AT, EXPIRES_AT, 1, null);

        // When
        InventoryReservation held = raw.evaluate(EXPIRES_AT.minusNanos(1000));
        InventoryReservation expired = held.evaluate(EXPIRES_AT);
        InventoryReservation committed = held.commit(orderId).evaluate(EXPIRES_AT);

        // Then
        Assertions.assertThat(held.effectiveReservedQuantity(line.skuId())).isEqualTo(line.quantity());
        Assertions.assertThat(held.effectiveReservedQuantity(otherSkuId)).isZero();
        Assertions.assertThat(expired.effectiveReservedQuantity(line.skuId())).isZero();
        Assertions.assertThat(committed.effectiveReservedQuantity(line.skuId())).isEqualTo(line.quantity());
        Assertions.assertThatIllegalStateException().isThrownBy(() -> raw.effectiveReservedQuantity(line.skuId()));
        Assertions.assertThatNullPointerException().isThrownBy(() -> held.effectiveReservedQuantity(null));
    }

    private InventoryReservation held(Instant evaluatedAt) {
        return snapshot(lines, EXPIRES_AT, evaluatedAt, 1);
    }

    private InventoryReservation snapshot(List<InventoryReservationLine> reservationLines, Instant expiresAt,
            Instant evaluatedAt, long version) {
        return new InventoryReservation(reservationId, checkoutId, null, InventoryReservationState.HELD,
                reservationLines, CREATED_AT, expiresAt, version, null).evaluate(evaluatedAt);
    }

    private InventoryReservation reservation(InventoryReservationState state, OrderId storedOrderId,
            ReleaseReason releaseReason, Instant evaluatedAt) {
        return new InventoryReservation(reservationId, checkoutId, storedOrderId, state,
                lines, CREATED_AT, EXPIRES_AT, 1, releaseReason).evaluate(evaluatedAt);
    }
}
