package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.validation.CodePointLength;
import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.VerificationId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.time.Instant;

public record MockVerification(
    @NotNull
    @Valid
    VerificationId id,
    @NotNull
    @Valid
    OperationDigest tokenDigest,
    @NotBlank
    @CodePointLength(max = 32)
    String keyVersion,
    @NotNull
    @Valid
    PaymentMethodId paymentMethodId,
    @NotNull
    Instant expiresAt,
    Instant usedAt
) {
    private static final Duration VALIDITY = Duration.ofMinutes(5);

    public MockVerification(VerificationId id, OperationDigest tokenDigest, String keyVersion,
            PaymentMethodId paymentMethodId, Instant expiresAt, Instant usedAt) {
        this.id = id;
        this.tokenDigest = tokenDigest;
        this.keyVersion = keyVersion;
        this.paymentMethodId = paymentMethodId;
        this.expiresAt = expiresAt;
        this.usedAt = usedAt;
        DomainValidator.validate(this);
        if (usedAt != null && !isWithinValidity(usedAt)) {
            throw new IllegalArgumentException("Verification use time is outside validity");
        }
    }

    public static MockVerification issue(VerificationId id, OperationDigest tokenDigest, String keyVersion,
            PaymentMethodId paymentMethodId, Instant now) {
        if (id == null || id.value().version() != 7 || id.value().variant() != 2) {
            throw new IllegalArgumentException("New verification identifier must be UUIDv7");
        }
        return new MockVerification(id, tokenDigest, keyVersion, paymentMethodId, now.plus(VALIDITY), null);
    }

    public MockVerification consume(PaymentMethodId expectedPaymentMethodId, Instant now) {
        if (!paymentMethodId.equals(expectedPaymentMethodId) || usedAt != null || !isWithinValidity(now)) {
            throw new IllegalStateException("Mock verification is not usable");
        }
        return new MockVerification(id, tokenDigest, keyVersion, paymentMethodId, expiresAt, now);
    }

    private boolean isWithinValidity(Instant now) {
        return !now.isBefore(expiresAt.minus(VALIDITY)) && now.isBefore(expiresAt);
    }

    @Override
    public String toString() {
        return "MockVerification[redacted]";
    }
}
