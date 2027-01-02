package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.validation.CodePointLength;
import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodState;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

public record PaymentMethod(
    @NotNull
    @Valid
    PaymentMethodId id,
    @NotNull
    @Valid
    PaymentCustomerId paymentCustomerId,
    @NotNull
    MockInstrumentCode mockInstrumentCode,
    @NotNull
    PaymentMethodState state,
    @NotBlank
    @CodePointLength(max = 128)
    String brand,
    @NotNull
    @Pattern(regexp = "[0-9]{4}")
    String lastFour,
    @NotNull
    Instant createdAt
) {
    public PaymentMethod(PaymentMethodId id, PaymentCustomerId paymentCustomerId, MockInstrumentCode mockInstrumentCode,
            PaymentMethodState state, String brand, String lastFour, Instant createdAt) {
        this.id = id;
        this.paymentCustomerId = paymentCustomerId;
        this.mockInstrumentCode = mockInstrumentCode;
        this.state = state;
        this.brand = brand;
        this.lastFour = lastFour;
        this.createdAt = createdAt;
        DomainValidator.validate(this);
        if (!Objects.equals(mockInstrumentCode.brand(), brand) || !Objects.equals(mockInstrumentCode.lastFour(), lastFour)) {
            throw new IllegalArgumentException("Mock instrument display does not match its fixture");
        }
    }

    public static PaymentMethod register(PaymentMethodId id, PaymentCustomerId paymentCustomerId,
            MockInstrumentCode mockInstrumentCode, Instant createdAt) {
        if (id == null || id.value().version() != 7 || id.value().variant() != 2) {
            throw new IllegalArgumentException("New payment method identifier must be UUIDv7");
        }
        if (mockInstrumentCode == null) {
            throw new IllegalArgumentException("Mock instrument fixture is required");
        }
        return new PaymentMethod(id, paymentCustomerId, mockInstrumentCode, PaymentMethodState.ACTIVE,
                mockInstrumentCode.brand(), mockInstrumentCode.lastFour(), createdAt);
    }

    public AuthorizationDecision decideAuthorization(Instant now, Duration validity) {
        if (state != PaymentMethodState.ACTIVE) {
            throw new IllegalStateException("Payment method is inactive");
        }
        return mockInstrumentCode == MockInstrumentCode.MOCK_DECLINE
                ? new AuthorizationDecision(AuthorizationOutcome.DECLINED, now, null, FailureCode.DECLINED)
                : AuthorizationDecision.authorized(now, validity);
    }

    PaymentMethod deactivate() {
        if (state == PaymentMethodState.INACTIVE) {
            return this;
        }
        return new PaymentMethod(id, paymentCustomerId, mockInstrumentCode, PaymentMethodState.INACTIVE, brand, lastFour, createdAt);
    }
}
