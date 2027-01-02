package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.validation.CodePointLength;
import com.netakiryosuke.ec.domain.validation.DomainValidator;
import com.netakiryosuke.ec.domain.valueobject.PurchaseAdmissionState;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record PurchaseAdmission(
        @NotNull UUID id,
        @NotNull UUID memberId,
        @NotNull UUID checkoutId,
        UUID orderId,
        @NotNull PurchaseAdmissionState state,
        @NotNull @CodePointLength(min = 1, max = 128) String operationKey,
        @PositiveOrZero @Max(9_007_199_254_740_991L) long version
) {
    public PurchaseAdmission(UUID id, UUID memberId, UUID checkoutId, UUID orderId, PurchaseAdmissionState state,
            String operationKey, long version) {
        this.id = id;
        this.memberId = memberId;
        this.checkoutId = checkoutId;
        this.orderId = orderId;
        this.state = state;
        this.operationKey = operationKey;
        this.version = version;
        DomainValidator.validate(this);
        if ((state == PurchaseAdmissionState.ORDER_ACTIVE && orderId == null)
                || ((state == PurchaseAdmissionState.ACTIVE || state == PurchaseAdmissionState.COMPENSATING)
                && orderId != null)) {
            throw new IllegalArgumentException("Purchase admission state conflicts with order");
        }
    }

    public static PurchaseAdmission begin(UUID id, UUID memberId, UUID checkoutId, String operationKey) {
        if (id == null || id.version() != 7 || id.variant() != 2) {
            throw new IllegalArgumentException("Invalid generated admission identifier");
        }
        return new PurchaseAdmission(id, memberId, checkoutId, null, PurchaseAdmissionState.ACTIVE, operationKey, 0);
    }

    /** 外部予約なしが確定した場合にのみ、未成立受付を閉じる。 */
    public PurchaseAdmission closeWithoutReservation(long expectedVersion) {
        if (state != PurchaseAdmissionState.ACTIVE || version != expectedVersion) {
            throw new IllegalStateException("Purchase admission version or state conflicts");
        }
        return new PurchaseAdmission(id, memberId, checkoutId, null, PurchaseAdmissionState.CLOSED, operationKey,
                Math.incrementExact(version));
    }

    public PurchaseAdmission beginCompensation(long expectedVersion) {
        if (state != PurchaseAdmissionState.ACTIVE || version != expectedVersion) {
            throw new IllegalStateException("Purchase admission version or state conflicts");
        }
        return new PurchaseAdmission(id, memberId, checkoutId, null, PurchaseAdmissionState.COMPENSATING, operationKey,
                Math.incrementExact(version));
    }

    /** 遅延成功を含む全外部補償の確定後にのみ呼ぶ。 */
    public PurchaseAdmission completeCompensation(long expectedVersion) {
        if (state != PurchaseAdmissionState.COMPENSATING || version != expectedVersion) {
            throw new IllegalStateException("Purchase admission version or state conflicts");
        }
        return new PurchaseAdmission(id, memberId, checkoutId, null, PurchaseAdmissionState.CLOSED, operationKey,
                Math.incrementExact(version));
    }
}
