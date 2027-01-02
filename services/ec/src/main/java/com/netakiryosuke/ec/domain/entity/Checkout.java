package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import com.netakiryosuke.ec.domain.valueobject.CheckoutAmounts;
import com.netakiryosuke.ec.domain.valueobject.CheckoutSelection;
import com.netakiryosuke.ec.domain.valueobject.CheckoutState;
import com.netakiryosuke.ec.domain.valueobject.DeliveryDestination;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public record Checkout(
        @NotNull UUID id,
        @NotNull UUID cartId,
        @NotNull UUID memberId,
        @PositiveOrZero @Max(9_007_199_254_740_991L) long cartVersion,
        @NotNull CheckoutState state,
        UUID inventoryReservationId,
        Instant expiresAt,
        @Valid DeliveryDestination deliveryDestination,
        @PositiveOrZero @Max(9_007_199_254_740_991L) long requestedPoints,
        UUID quoteId,
        @PositiveOrZero @Max(9_007_199_254_740_991L) Long quoteVersion,
        @Valid CheckoutAmounts amounts,
        @NotNull Instant createdAt,
        @PositiveOrZero @Max(9_007_199_254_740_991L) long version,
        UUID orderId,
        @NotNull @Size(min = 1, max = 100) List<@NotNull @Valid CheckoutSelection> selections,
        @NotNull @Size(max = 100) List<@NotNull @Valid CheckoutLine> lines
) {
    private static final Duration INITIAL_HOLD = Duration.ofMinutes(15);
    private static final Duration PAYMENT_HOLD = Duration.ofMinutes(5);

    public Checkout(UUID id, UUID cartId, UUID memberId, long cartVersion, CheckoutState state,
            UUID inventoryReservationId, Instant expiresAt, DeliveryDestination deliveryDestination,
            long requestedPoints, UUID quoteId, Long quoteVersion, CheckoutAmounts amounts, Instant createdAt,
            long version, UUID orderId, List<CheckoutSelection> selections, List<CheckoutLine> lines) {
        this.id = id;
        this.cartId = cartId;
        this.memberId = memberId;
        this.cartVersion = cartVersion;
        this.state = state;
        this.inventoryReservationId = inventoryReservationId;
        this.expiresAt = expiresAt;
        this.deliveryDestination = deliveryDestination;
        this.requestedPoints = requestedPoints;
        this.quoteId = quoteId;
        this.quoteVersion = quoteVersion;
        this.amounts = amounts;
        this.createdAt = createdAt;
        this.version = version;
        this.orderId = orderId;
        this.selections = selections == null ? null : Collections.unmodifiableList(new ArrayList<>(selections));
        this.lines = lines == null ? null : Collections.unmodifiableList(new ArrayList<>(lines));
        DomainValidator.validate(this);
        validateLifecycle();
        validateQuote();
    }

    public static Checkout request(UUID id, Cart cart, List<UUID> skuIds, List<UUID> lineIds, Instant createdAt) {
        if (id == null || id.version() != 7 || id.variant() != 2 || cart == null) {
            throw new IllegalArgumentException("Invalid generated checkout identifier or cart");
        }
        List<CartItem> items = cart.selectItemsForCheckout(skuIds);
        if (lineIds == null || lineIds.size() != items.size()) {
            throw new IllegalArgumentException("Invalid checkout selection identifiers");
        }
        List<CheckoutSelection> selections = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            CartItem item = items.get(i);
            UUID lineId = lineIds.get(i);
            if (lineId == null || lineId.version() != 7 || lineId.variant() != 2) {
                throw new IllegalArgumentException("Invalid generated checkout line identifier");
            }
            selections.add(new CheckoutSelection(id, lineId, cart.id(), item.skuId(), item.quantity(),
                    item.lineVersion()));
        }
        return new Checkout(id, cart.id(), cart.ownerMemberId(), cart.version(), CheckoutState.REQUESTING,
                null, null, null, 0, null, null, null, createdAt, 0, null, selections, List.of());
    }

    /** 在庫側で全SKUの引当成功と固定見積が確定した場合にのみ更新する。 */
    public Checkout open(long expectedVersion, UUID reservationId, Instant reservationExpiresAt,
            Instant evaluatedAt, UUID newQuoteId, long newQuoteVersion, CheckoutAmounts newAmounts,
            List<CheckoutLine> quotedLines) {
        requireState(CheckoutState.REQUESTING, expectedVersion);
        if (reservationId == null || reservationExpiresAt == null || evaluatedAt == null
                || reservationExpiresAt.isAfter(evaluatedAt.plus(INITIAL_HOLD))
                || !evaluatedAt.isBefore(reservationExpiresAt) || newAmounts == null
                || newAmounts.pointDiscountAmount() != 0) {
            throw new IllegalArgumentException("Invalid initial checkout reservation or quote");
        }
        return new Checkout(id, cartId, memberId, cartVersion, CheckoutState.OPEN, reservationId,
                reservationExpiresAt, null, 0, newQuoteId, newQuoteVersion, newAmounts,
                createdAt, Math.incrementExact(version), null, selections, quotedLines);
    }

    /** 本人・最新資格・ポイント利用資格・見積再計算をApplicationで検証後に更新する。 */
    public Checkout update(long expectedVersion, Instant evaluatedAt, DeliveryDestination destination,
            long points, UUID newQuoteId, long newQuoteVersion, CheckoutAmounts newAmounts,
            List<CheckoutLine> quotedLines) {
        requireState(CheckoutState.OPEN, expectedVersion);
        requireActive(evaluatedAt);
        if (newQuoteVersion <= quoteVersion || newQuoteId == null) {
            throw new IllegalArgumentException("Checkout quote version conflicts");
        }
        return new Checkout(id, cartId, memberId, cartVersion, state, inventoryReservationId, expiresAt,
                destination, points, newQuoteId, newQuoteVersion, newAmounts, createdAt,
                Math.incrementExact(version), null, selections, quotedLines);
    }

    /** 最大20分の上限は在庫正本が判定する。成功結果の期限とserverNowを照合し、5分未確保の結果は採用しない。 */
    public Checkout extend(long expectedVersion, Instant evaluatedAt, Instant confirmedExpiresAt) {
        requireState(CheckoutState.PROCESSING, expectedVersion);
        requireActive(evaluatedAt);
        Instant required = evaluatedAt.plus(PAYMENT_HOLD);
        Instant target = expiresAt.isAfter(required) ? expiresAt : required;
        if (!target.equals(confirmedExpiresAt)) {
            throw new IllegalArgumentException("Invalid confirmed reservation extension");
        }
        if (target.equals(expiresAt)) {
            return this;
        }
        return copy(state, target, deliveryDestination, null);
    }

    /** 外部決済操作の前に、同じTXで受付・試行権・操作キーを固定する。 */
    public Checkout beginPayment(long expectedVersion, Instant evaluatedAt) {
        requireState(CheckoutState.OPEN, expectedVersion);
        requireActive(evaluatedAt);
        if (deliveryDestination == null) {
            throw new IllegalStateException("Checkout payment conditions are incomplete");
        }
        return copy(CheckoutState.PROCESSING, expiresAt, deliveryDestination, null);
    }

    /** 試行権と在庫延長結果を確定した後、外部ポイント予約・PSP操作を開始できるか確認する。 */
    public void requirePaymentReady(long expectedVersion, Instant evaluatedAt) {
        requireState(CheckoutState.PROCESSING, expectedVersion);
        requireActive(evaluatedAt);
        if (evaluatedAt.plus(PAYMENT_HOLD).isAfter(expiresAt)) {
            throw new IllegalStateException("Checkout payment hold is insufficient");
        }
    }

    /** PSP/ポイント等の成功が確定した場合に限る。 */
    public Checkout beginFinalization(long expectedVersion, Instant evaluatedAt) {
        requireState(CheckoutState.PROCESSING, expectedVersion);
        requireActive(evaluatedAt);
        return copy(CheckoutState.FINALIZING, expiresAt, deliveryDestination, null);
    }

    /** 全外部補償が確定し、旧試行が非成立と不可逆に確定した場合に限る。 */
    public Checkout reopenAfterCompensation(long expectedVersion, Instant evaluatedAt) {
        requireState(CheckoutState.PROCESSING, expectedVersion);
        requireActive(evaluatedAt);
        return copy(CheckoutState.OPEN, expiresAt, deliveryDestination, null);
    }

    /** 注文成立・配送先転記・受付引継ぎと同じTXで呼び出す。 */
    public Checkout complete(long expectedVersion, Instant evaluatedAt, UUID acceptedOrderId) {
        requireState(CheckoutState.FINALIZING, expectedVersion);
        requireActive(evaluatedAt);
        return copy(CheckoutState.COMPLETED, expiresAt, null, acceptedOrderId);
    }

    /** 補償の開始前に、受付・処理権・版とともに未成立を確定する。 */
    public Checkout cancel(long expectedVersion) {
        requireUnfinished(expectedVersion);
        return copy(CheckoutState.CANCELLED, expiresAt, null, null);
    }

    public Checkout expire(long expectedVersion, Instant evaluatedAt) {
        requireUnfinished(expectedVersion);
        if (expiresAt == null || evaluatedAt == null || evaluatedAt.isBefore(expiresAt)) {
            throw new IllegalStateException("Checkout expiry is not confirmed");
        }
        return copy(CheckoutState.EXPIRED, expiresAt, null, null);
    }

    private void requireState(CheckoutState expected, long expectedVersion) {
        if (state != expected || version != expectedVersion) {
            throw new IllegalStateException("Checkout state or version conflicts");
        }
    }

    private void requireUnfinished(long expectedVersion) {
        if (state.isTerminal() || version != expectedVersion) {
            throw new IllegalStateException("Checkout state or version conflicts");
        }
    }

    private void requireActive(Instant evaluatedAt) {
        if (evaluatedAt == null || expiresAt == null
                || !evaluatedAt.isBefore(expiresAt)) {
            throw new IllegalStateException("Checkout reservation is not active");
        }
    }

    private Checkout copy(CheckoutState next, Instant expiry, DeliveryDestination destination, UUID acceptedOrderId) {
        return new Checkout(id, cartId, memberId, cartVersion, next, inventoryReservationId, expiry,
                destination, requestedPoints, quoteId, quoteVersion, amounts, createdAt, Math.incrementExact(version),
                acceptedOrderId, selections, lines);
    }

    private void validateLifecycle() {
        boolean held = inventoryReservationId != null;
        if (held != (expiresAt != null)) {
            throw new IllegalArgumentException("Checkout reservation is inconsistent");
        }
        boolean requiresHold = state == CheckoutState.OPEN || state == CheckoutState.PROCESSING
                || state == CheckoutState.FINALIZING || state == CheckoutState.COMPLETED
                || state == CheckoutState.EXPIRED;
        if ((requiresHold && !held) || (state == CheckoutState.REQUESTING && (held || deliveryDestination != null))
                || (state.isTerminal() && deliveryDestination != null)
                || ((state == CheckoutState.PROCESSING || state == CheckoutState.FINALIZING)
                && deliveryDestination == null)
                || ((state == CheckoutState.COMPLETED) != (orderId != null))) {
            throw new IllegalArgumentException("Checkout lifecycle is inconsistent");
        }
    }

    private void validateQuote() {
        Map<UUID, CheckoutSelection> selected = new HashMap<>();
        Set<UUID> skuIds = new HashSet<>();
        for (CheckoutSelection selection : selections) {
            if (!id.equals(selection.checkoutId()) || !cartId.equals(selection.cartId())
                    || selection.cartLineVersion() > cartVersion
                    || selected.put(selection.lineId(), selection) != null || !skuIds.add(selection.skuId())) {
                throw new IllegalArgumentException("Checkout selection is inconsistent");
            }
        }
        boolean quoted = quoteId != null;
        if (quoted != (quoteVersion != null) || quoted != (amounts != null)
                || (quoted && lines.size() != selections.size())
                || (!quoted && (!lines.isEmpty() || requestedPoints != 0))
                || (quoted != (inventoryReservationId != null))) {
            throw new IllegalArgumentException("Checkout quote is inconsistent");
        }
        if (!quoted) {
            return;
        }
        long gross = 0;
        long points = 0;
        long charge = 0;
        long tax = 0;
        long earned = 0;
        for (CheckoutLine line : lines) {
            CheckoutSelection selection = selected.remove(line.lineId());
            if (selection == null || !id.equals(line.checkoutId()) || !cartId.equals(line.cartId())
                    || !selection.skuId().equals(line.skuId()) || selection.quantity() != line.quantity()
                    || selection.cartLineVersion() != line.cartLineVersion()) {
                throw new IllegalArgumentException("Checkout quoted line does not match selection");
            }
            gross = Math.addExact(gross, line.grossAmount());
            points = Math.addExact(points, line.usedPoints());
            charge = Math.addExact(charge, line.chargeAmount());
            tax = Math.addExact(tax, line.taxAmount());
            earned = Math.addExact(earned, line.estimatedEarnedPoints());
        }
        if (gross != amounts.grossAmount() || points != amounts.pointDiscountAmount() || points != requestedPoints
                || Math.addExact(charge, amounts.shippingAmount()) != amounts.chargeAmount()
                || tax > amounts.taxAmount() || amounts.taxAmount() - tax > amounts.shippingAmount()
                || earned != amounts.estimatedEarnedPoints()) {
            throw new IllegalArgumentException("Checkout quote amounts are inconsistent");
        }
    }

    @Override
    public String toString() {
        return "Checkout[redacted]";
    }
}
