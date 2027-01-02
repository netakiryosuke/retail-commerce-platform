package com.netakiryosuke.ec.application.port;

import com.netakiryosuke.ec.domain.entity.Checkout;
import java.time.Instant;
import java.util.UUID;

/**
 * 在庫正本の同期予約・期限・解除結果。通信結果が不明な場合は未実行とみなさない。
 * 操作キーはECの永続操作から受け取り、再送時も変更しない。
 */
public interface CheckoutInventory {
    Reservation reserve(Checkout checkout, String operationKey);

    Reservation inspect(UUID reservationId);

    ReleaseOutcome release(UUID reservationId, String operationKey);

    enum ReservationOutcome { HELD, REJECTED, UNKNOWN }

    enum ReleaseOutcome { RELEASED, UNKNOWN }

    record Reservation(ReservationOutcome outcome, UUID id, Instant expiresAt, Instant serverNow) {}
}
