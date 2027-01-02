package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.validation.CodePointLength;
import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantRefundReference;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationState;
import com.netakiryosuke.mockpsp.domain.valueobject.RefundId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

public record Refund(
    @NotNull
    @Valid
    RefundId id,
    @NotNull
    @Valid
    CaptureId captureId,
    @NotBlank
    @CodePointLength(max = 128)
    String merchantId,
    @NotNull
    @Valid
    MerchantRefundReference merchantRefundReference,
    @NotNull
    @Valid
    Money amount,
    @NotNull
    OperationState state,
    @NotNull
    @Valid
    OperationDecision decision
) {
    public Refund(RefundId id, CaptureId captureId, String merchantId,
            MerchantRefundReference merchantRefundReference, Money amount,
            OperationState state, OperationDecision decision) {
        this.id = id;
        this.captureId = captureId;
        this.merchantId = merchantId;
        this.merchantRefundReference = merchantRefundReference;
        this.amount = amount;
        this.state = state;
        this.decision = decision;
        DomainValidator.validate(this);
        if (!decision.permitsState(state)) {
            throw new IllegalArgumentException("Refund state conflicts with fixed outcome");
        }
    }

    public static Refund accept(RefundId id, CaptureId captureId, String merchantId,
            MerchantRefundReference merchantRefundReference, Money amount, OperationDecision decision, Instant now) {
        if (id.value().version() != 7 || id.value().variant() != 2) {
            throw new IllegalArgumentException("New mock PSP identifier must be UUIDv7");
        }
        if (decision.effectiveAt().isBefore(now)) {
            throw new IllegalArgumentException("Scheduled outcome predates acceptance");
        }
        return new Refund(id, captureId, merchantId, merchantRefundReference, amount,
                decision.effectiveStateAt(now), decision);
    }

    public Refund resolve(Instant now) {
        if (state != OperationState.PENDING) {
            return this;
        }
        OperationState resolved = decision.effectiveStateAt(now);
        return resolved == state ? this : new Refund(id, captureId, merchantId, merchantRefundReference, amount,
                resolved, decision);
    }

    public Instant completedAt() {
        return state == OperationState.PENDING ? null : decision.effectiveAt();
    }

    public FailureCode failureCode() {
        return state == OperationState.FAILED ? decision.failureCode() : null;
    }

    @Override
    public String toString() {
        return "Refund[redacted]";
    }
}
