package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.validation.CodePointLength;
import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationState;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationState;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.util.UUID;

public record Authorization(
    @NotNull
    @Valid
    AuthorizationId id,
    @NotNull
    @Valid
    PaymentMethodId paymentMethodId,
    @NotBlank
    @CodePointLength(max = 128)
    String merchantId,
    @NotNull
    @Valid
    MerchantAttemptId merchantAttemptId,
    @NotNull
    @Valid
    Money amount,
    @NotNull
    AuthorizationState state,
    @NotNull
    @Valid
    AuthorizationDecision decision,
    Instant expiresAt,
    @PositiveOrZero
    long version,
    @Valid
    AuthorizationVoid authorizationVoid,
    @Valid
    Capture capture
) {
    public Authorization(AuthorizationId id, PaymentMethodId paymentMethodId, String merchantId,
            MerchantAttemptId merchantAttemptId, Money amount, AuthorizationState state,
            AuthorizationDecision decision, Instant expiresAt, long version,
            AuthorizationVoid authorizationVoid, Capture capture) {
        this.id = id;
        this.paymentMethodId = paymentMethodId;
        this.merchantId = merchantId;
        this.merchantAttemptId = merchantAttemptId;
        this.amount = amount;
        this.state = state;
        this.decision = decision;
        this.expiresAt = expiresAt;
        this.version = version;
        this.authorizationVoid = authorizationVoid;
        this.capture = capture;
        DomainValidator.validate(this);
        validateState();
    }

    public static AuthorizationAcceptance accept(AuthorizationId id, PaymentCustomer paymentCustomer,
            String merchantId, PaymentMethodId paymentMethodId, MerchantAttemptId merchantAttemptId,
            Money authorizationAmount, MockVerification verification, AuthorizationDecision decision,
            Instant now) {
        requireNewIdentifier(id.value());
        requireFutureOrCurrent(decision.effectiveAt(), now);
        PaymentMethod paymentMethod = paymentCustomer.requireActivePaymentMethod(merchantId, paymentMethodId);
        if (paymentMethod.mockInstrumentCode() == MockInstrumentCode.MOCK_DECLINE
                && decision.outcome() != AuthorizationOutcome.DECLINED) {
            throw new IllegalArgumentException("Decline fixture cannot be authorized");
        }
        MockVerification consumed = verification.consume(paymentMethod.id(), now);
        AuthorizationState initialState = AuthorizationState.PENDING;
        Instant expiration = null;
        if (!now.isBefore(decision.effectiveAt())) {
            initialState = decision.outcome() == AuthorizationOutcome.AUTHORIZED
                    ? AuthorizationState.AUTHORIZED : AuthorizationState.DECLINED;
            if (initialState == AuthorizationState.AUTHORIZED) {
                expiration = decision.plannedExpiresAt();
            }
        }
        Authorization authorization = new Authorization(id, paymentMethodId, merchantId, merchantAttemptId,
                authorizationAmount, initialState, decision, expiration, 0, null, null);
        return new AuthorizationAcceptance(authorization, consumed, now);
    }

    public Authorization resolve(Instant now) {
        if (state == AuthorizationState.PENDING && !now.isBefore(decision.effectiveAt())) {
            if (decision.outcome() == AuthorizationOutcome.DECLINED) {
                return transition(AuthorizationState.DECLINED, null, null, null);
            }
            Instant expiration = decision.plannedExpiresAt();
            return transition(now.isBefore(expiration) ? AuthorizationState.AUTHORIZED : AuthorizationState.EXPIRED,
                    expiration, null, null);
        }
        if (state == AuthorizationState.CAPTURE_PENDING) {
            Capture resolvedCapture = capture.resolve(now);
            if (resolvedCapture.state() == OperationState.PENDING) {
                return this;
            }
            AuthorizationState nextState = resolvedCapture.state() == OperationState.SUCCEEDED
                    ? AuthorizationState.CAPTURED : authorizedOrExpired(now);
            return transition(nextState, expiresAt, authorizationVoid, resolvedCapture);
        }
        if (state == AuthorizationState.VOID_PENDING) {
            AuthorizationVoid resolvedVoid = authorizationVoid.resolve(now);
            if (resolvedVoid.state() == OperationState.PENDING) {
                return this;
            }
            AuthorizationState nextState = resolvedVoid.state() == OperationState.SUCCEEDED
                    ? AuthorizationState.VOIDED : authorizedOrExpired(now);
            return transition(nextState, expiresAt, resolvedVoid, capture);
        }
        if (state == AuthorizationState.AUTHORIZED && !now.isBefore(expiresAt)) {
            return transition(AuthorizationState.EXPIRED, expiresAt, authorizationVoid, capture);
        }
        return this;
    }

    public Authorization beginCapture(CaptureId captureId, Money captureAmount, OperationDecision captureDecision,
            Instant now) {
        Authorization current = resolve(now);
        if (current.state != AuthorizationState.AUTHORIZED || current.capture != null
                || now.isBefore(current.decision.effectiveAt())) {
            throw new IllegalStateException("Authorization cannot be captured");
        }
        if (!current.amount.equals(captureAmount)) {
            throw new IllegalArgumentException("Capture must use the full authorized amount");
        }
        requireNewIdentifier(captureId.value());
        requireFutureOrCurrent(captureDecision.effectiveAt(), now);
        OperationState operationState = captureDecision.effectiveStateAt(now);
        Capture nextCapture = new Capture(captureId, id, captureAmount, operationState, now, captureDecision);
        AuthorizationState nextState = switch (operationState) {
            case PENDING -> AuthorizationState.CAPTURE_PENDING;
            case SUCCEEDED -> AuthorizationState.CAPTURED;
            case FAILED -> AuthorizationState.AUTHORIZED;
        };
        return current.transition(nextState, current.expiresAt, current.authorizationVoid, nextCapture);
    }

    public Authorization beginVoid(OperationDecision voidDecision, Instant now) {
        Authorization current = resolve(now);
        if (current.authorizationVoid != null) {
            throw new IllegalStateException("Authorization already has a void operation");
        }
        if (current.state == AuthorizationState.EXPIRED) {
            if (now.isBefore(current.expiresAt)) {
                throw new IllegalStateException("Clock precedes expired authorization");
            }
            OperationDecision noAction = new OperationDecision(OperationOutcome.SUCCEEDED, now, null);
            AuthorizationVoid completedVoid = new AuthorizationVoid(id, OperationState.SUCCEEDED, noAction);
            return current.transition(AuthorizationState.EXPIRED, current.expiresAt, completedVoid, current.capture);
        }
        if (current.state != AuthorizationState.AUTHORIZED || now.isBefore(current.decision.effectiveAt())) {
            throw new IllegalStateException("Authorization cannot be voided");
        }
        requireFutureOrCurrent(voidDecision.effectiveAt(), now);
        OperationState operationState = voidDecision.effectiveStateAt(now);
        AuthorizationVoid nextVoid = new AuthorizationVoid(id, operationState, voidDecision);
        AuthorizationState nextState = switch (operationState) {
            case PENDING -> AuthorizationState.VOID_PENDING;
            case SUCCEEDED -> AuthorizationState.VOIDED;
            case FAILED -> AuthorizationState.AUTHORIZED;
        };
        return current.transition(nextState, current.expiresAt, nextVoid, current.capture);
    }

    public Instant authorizedAt() {
        return state == AuthorizationState.PENDING || state == AuthorizationState.DECLINED
                ? null : decision.effectiveAt();
    }

    public FailureCode failureCode() {
        return state == AuthorizationState.DECLINED ? decision.failureCode() : null;
    }

    private AuthorizationState authorizedOrExpired(Instant now) {
        return now.isBefore(expiresAt) ? AuthorizationState.AUTHORIZED : AuthorizationState.EXPIRED;
    }

    private Authorization transition(AuthorizationState nextState, Instant expiration,
            AuthorizationVoid nextVoid, Capture nextCapture) {
        return new Authorization(id, paymentMethodId, merchantId, merchantAttemptId, amount, nextState,
                decision, expiration, Math.incrementExact(version), nextVoid, nextCapture);
    }

    private void validateState() {
        if (state == AuthorizationState.PENDING || state == AuthorizationState.DECLINED) {
            if (expiresAt != null || capture != null || authorizationVoid != null
                    || (state == AuthorizationState.DECLINED && decision.outcome() != AuthorizationOutcome.DECLINED)) {
                throw new IllegalArgumentException("Non-authorized state has inconsistent history");
            }
            return;
        }
        if (decision.outcome() != AuthorizationOutcome.AUTHORIZED || expiresAt == null
                || !expiresAt.equals(decision.plannedExpiresAt())) {
            throw new IllegalArgumentException("Authorized state lacks valid authorization");
        }
        // 遅延確定時刻からは受付が期限内だったか判断できない。
        if (capture != null && (!id.equals(capture.authorizationId()) || !amount.equals(capture.amount())
                || capture.acceptedAt().isBefore(decision.effectiveAt())
                || !capture.acceptedAt().isBefore(expiresAt))) {
            throw new IllegalArgumentException("Capture does not belong to authorization");
        }
        if (authorizationVoid != null && (!id.equals(authorizationVoid.authorizationId())
                || authorizationVoid.decision().effectiveAt().isBefore(decision.effectiveAt()))) {
            throw new IllegalArgumentException("Void does not belong to authorization");
        }
        OperationState captureState = capture == null ? null : capture.state();
        OperationState voidState = authorizationVoid == null ? null : authorizationVoid.state();
        boolean captureSettledWithoutSuccess = captureState == null || captureState == OperationState.FAILED;
        boolean voidSettledWithoutSuccess = voidState == null || voidState == OperationState.FAILED;
        boolean validHistory = switch (state) {
            case AUTHORIZED -> captureSettledWithoutSuccess && voidSettledWithoutSuccess;
            case CAPTURE_PENDING -> captureState == OperationState.PENDING && voidSettledWithoutSuccess;
            case CAPTURED -> captureState == OperationState.SUCCEEDED && voidSettledWithoutSuccess;
            case VOID_PENDING -> voidState == OperationState.PENDING && captureSettledWithoutSuccess;
            case VOIDED -> voidState == OperationState.SUCCEEDED && captureSettledWithoutSuccess;
            case EXPIRED -> captureSettledWithoutSuccess && (voidSettledWithoutSuccess
                    || (voidState == OperationState.SUCCEEDED && !authorizationVoid.completedAt().isBefore(expiresAt)));
            case PENDING, DECLINED -> false;
        };
        if (!validHistory) {
            throw new IllegalArgumentException("Authorization and operation histories conflict");
        }
    }

    private static void requireFutureOrCurrent(Instant effectiveAt, Instant now) {
        if (effectiveAt.isBefore(now)) {
            throw new IllegalArgumentException("Scheduled outcome predates acceptance");
        }
    }

    private static void requireNewIdentifier(UUID identifier) {
        if (identifier.version() != 7 || identifier.variant() != 2) {
            throw new IllegalArgumentException("New mock PSP identifier must be UUIDv7");
        }
    }
}
