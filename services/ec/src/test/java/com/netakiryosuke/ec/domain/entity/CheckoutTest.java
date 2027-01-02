package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.valueobject.CheckoutAmounts;
import com.netakiryosuke.ec.domain.valueobject.CheckoutSelection;
import com.netakiryosuke.ec.domain.valueobject.CheckoutState;
import com.netakiryosuke.ec.domain.valueobject.DeliveryDestination;
import com.netakiryosuke.ec.domain.valueobject.PriceType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CheckoutTest {
    private static final Instant HELD_AT = Instant.parse("2027-01-01T00:00:30Z");
    private static final Instant EXPIRY = HELD_AT.plusSeconds(900);
    private static final UUID CHECKOUT_ID = UUID.fromString("01944ab0-0000-7000-8000-000000000001");
    private static final UUID LINE_ID = UUID.fromString("01944ab0-0000-7000-8000-000000000002");
    private static final UUID CART_ID = UUID.fromString("01944ab0-0000-7000-8000-000000000003");
    private static final UUID SKU = UUID.randomUUID();
    private static final UUID MEMBER = UUID.randomUUID();
    private static final UUID RESERVATION = UUID.randomUUID();
    private static final UUID QUOTE = UUID.randomUUID();
    private static final UUID CATEGORY = UUID.randomUUID();
    private static final UUID PRICE = UUID.randomUUID();
    private static final UUID TAX = UUID.randomUUID();
    private static final CheckoutAmounts INITIAL_AMOUNTS = new CheckoutAmounts(1000, 0, 100, 1100, 100, 1000, 9);
    private static final DeliveryDestination DESTINATION = new DeliveryDestination(
            "宛名", "1000001", "東京都", "千代田区", "1-1", null, "09000000000");

    @Test
    @DisplayName("引当不明時の選択明細を保持して、見積未確定を金額ゼロで表さない")
    void keepsUnquotedSelection() {
        // Given
        Checkout checkout = requested();
        // When
        CheckoutSelection selected = checkout.selections().getFirst();
        // Then
        Assertions.assertThat(checkout.state()).isEqualTo(CheckoutState.REQUESTING);
        Assertions.assertThat(selected.checkoutId()).isEqualTo(CHECKOUT_ID);
        Assertions.assertThat(selected.lineId()).isEqualTo(LINE_ID);
        Assertions.assertThat(selected.quantity()).isEqualTo(1);
        Assertions.assertThat(checkout.quoteVersion()).isNull();
        Assertions.assertThat(checkout.amounts()).isNull();
        Assertions.assertThat(checkout.lines()).isEmpty();
        Assertions.assertThat(checkout.expiresAt()).isNull();
    }

    @Test
    @DisplayName("在庫側の全SKU引当成功時刻から正確に15分の期限を開く")
    void opensOnlyWithMatchingReservationAndQuote() {
        // Given
        Checkout checkout = requested();
        // When
        Checkout opened = opened();
        // Then
        Assertions.assertThat(opened.state()).isEqualTo(CheckoutState.OPEN);
        Assertions.assertThat(opened.version()).isEqualTo(1);
        Assertions.assertThat(opened.expiresAt()).isEqualTo(EXPIRY);
        Assertions.assertThat(opened.amounts()).isEqualTo(INITIAL_AMOUNTS);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                checkout.open(0, RESERVATION, EXPIRY.plusSeconds(1), HELD_AT,
                        QUOTE, 1, INITIAL_AMOUNTS, List.of(line(0))));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                checkout.open(0, RESERVATION, EXPIRY, EXPIRY,
                        QUOTE, 1, INITIAL_AMOUNTS, List.of(line(0))));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                checkout.open(0, RESERVATION, EXPIRY, HELD_AT,
                        QUOTE, 1, INITIAL_AMOUNTS, List.of()));
    }

    @Test
    @DisplayName("確定見積は選択明細・送料を含む親金額と一致しなければならない")
    void verifiesParentQuoteAndImmutableSelections() {
        // Given
        Checkout checkout = requested();
        CheckoutAmounts incorrect = new CheckoutAmounts(1000, 0, 100, 1100, 90, 1010, 9);
        List<CheckoutLine> mutable = new ArrayList<>(List.of(line(0)));
        // When
        Checkout opened = checkout.open(0, RESERVATION, EXPIRY, HELD_AT,
                QUOTE, 1, INITIAL_AMOUNTS, mutable);
        mutable.clear();
        // Then
        Assertions.assertThat(opened.lines()).hasSize(1);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                checkout.open(0, RESERVATION, EXPIRY, HELD_AT, QUOTE, 1, incorrect, List.of(line(0))));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                checkout.open(0, RESERVATION, EXPIRY, HELD_AT, QUOTE, 1,
                        INITIAL_AMOUNTS, List.of(line(100))));
    }

    @Test
    @DisplayName("入力更新はOPENかつ期限内・現行版に限り、ポイント配賦と見積版を更新する")
    void updatesInputsWithVersionAndQuote() {
        // Given
        Checkout opened = opened();
        CheckoutAmounts updated = new CheckoutAmounts(1000, 100, 100, 1000, 91, 909, 8);
        // When
        Checkout changed = opened.update(1, HELD_AT, DESTINATION, 100, UUID.randomUUID(), 2,
                updated, List.of(line(100)));
        // Then
        Assertions.assertThat(changed.requestedPoints()).isEqualTo(100);
        Assertions.assertThat(changed.quoteVersion()).isEqualTo(2);
        Assertions.assertThat(changed.deliveryDestination()).isEqualTo(DESTINATION);
        Assertions.assertThat(changed.selections()).isEqualTo(opened.selections());
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                opened.update(0, HELD_AT, DESTINATION, 100, UUID.randomUUID(), 2, updated, List.of(line(100))));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                opened.update(1, EXPIRY, DESTINATION, 100, UUID.randomUUID(), 2, updated, List.of(line(100))));
    }

    @Test
    @DisplayName("在庫の延長成功結果で残り5分を確認し、上限到達による不足結果を採用しない")
    void extendsOnlyWithinOriginalHoldLimit() {
        // Given
        Checkout checkout = ready();
        Instant now = HELD_AT.plusSeconds(840);
        Checkout processing = checkout.beginPayment(checkout.version(), now);
        // When
        Checkout extended = processing.extend(processing.version(), now, now.plusSeconds(300));
        Instant later = HELD_AT.plusSeconds(1100);
        // Then
        Assertions.assertThat(extended.expiresAt()).isEqualTo(now.plusSeconds(300));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                processing.requirePaymentReady(processing.version(), now));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                extended.extend(extended.version(), later, HELD_AT.plusSeconds(1200)));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> extended.requirePaymentReady(extended.version(), later));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                processing.extend(processing.version(), EXPIRY, EXPIRY.plusSeconds(300)));
        Assertions.assertThatCode(() -> extended.requirePaymentReady(extended.version(), now)).doesNotThrowAnyException();
        Assertions.assertThat(extended.state()).isEqualTo(CheckoutState.PROCESSING);
    }

    @Test
    @DisplayName("決済失敗補償確定後のみ再OPENし、成立後は配送先を消去して取消・失効できない")
    void completesAndPreventsTerminalRevival() {
        // Given
        Checkout ready = ready();
        Checkout processing = ready.beginPayment(ready.version(), HELD_AT);
        Checkout reopened = processing.reopenAfterCompensation(processing.version(), HELD_AT);
        Checkout retry = reopened.beginPayment(reopened.version(), HELD_AT);
        Checkout finalizing = retry.beginFinalization(retry.version(), HELD_AT);
        UUID orderId = UUID.randomUUID();
        // When
        Checkout completed = finalizing.complete(finalizing.version(), HELD_AT, orderId);
        // Then
        Assertions.assertThat(completed.orderId()).isEqualTo(orderId);
        Assertions.assertThat(completed.deliveryDestination()).isNull();
        Assertions.assertThat(completed.state()).isEqualTo(CheckoutState.COMPLETED);
        Assertions.assertThat(completed.amounts()).isEqualTo(ready.amounts());
        Assertions.assertThatIllegalStateException().isThrownBy(() -> completed.cancel(completed.version()));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> completed.expire(completed.version(), EXPIRY));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                finalizing.complete(finalizing.version(), EXPIRY, orderId));
    }

    @Test
    @DisplayName("期限境界の失効・明示取消は配送先を消し、未知の開始結果を復活させない")
    void endsWithoutRevivingLateSuccess() {
        // Given
        Checkout checkout = ready();
        Checkout cancelled = requested().cancel(0);
        // When
        Checkout expired = checkout.expire(checkout.version(), EXPIRY);
        Checkout explicit = checkout.cancel(checkout.version());
        // Then
        Assertions.assertThat(expired.state()).isEqualTo(CheckoutState.EXPIRED);
        Assertions.assertThat(expired.deliveryDestination()).isNull();
        Assertions.assertThat(explicit.deliveryDestination()).isNull();
        Assertions.assertThat(explicit.amounts()).isEqualTo(checkout.amounts());
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                checkout.expire(checkout.version(), EXPIRY.minusNanos(1)));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                cancelled.open(cancelled.version(), RESERVATION, EXPIRY, HELD_AT,
                        QUOTE, 1, INITIAL_AMOUNTS, List.of(line(0))));
        Assertions.assertThat(checkout.toString()).doesNotContain(DESTINATION.recipientName());
        Assertions.assertThat(DESTINATION.toString()).doesNotContain(DESTINATION.phone());
    }

    private Checkout requested() {
        Cart cart = Cart.owned(CART_ID, MEMBER).addItem(SKU, 1, 0);
        return Checkout.request(CHECKOUT_ID, cart, List.of(SKU), List.of(LINE_ID), HELD_AT.minusSeconds(30));
    }

    private Checkout opened() {
        return requested().open(0, RESERVATION, EXPIRY, HELD_AT, QUOTE, 1,
                INITIAL_AMOUNTS, List.of(line(0)));
    }

    private Checkout ready() {
        return opened().update(1, HELD_AT, DESTINATION, 0, UUID.randomUUID(), 2,
                INITIAL_AMOUNTS, List.of(line(0)));
    }

    private CheckoutLine line(long points) {
        long tax = points == 0 ? 91 : 82;
        long charge = 1000 - points;
        return new CheckoutLine(CHECKOUT_ID, LINE_ID, CART_ID, SKU, 1, 1, CATEGORY,
                "分類", "商品", 1, 1000, PriceType.INCLUSIVE, PRICE, TAX, "version-1", 1000,
                true, true, true, true, 1000, points, charge, tax, charge - tax, points == 0 ? 9 : 8);
    }
}
