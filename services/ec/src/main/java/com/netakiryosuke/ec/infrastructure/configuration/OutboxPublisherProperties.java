package com.netakiryosuke.ec.infrastructure.configuration;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("ec.outbox")
public record OutboxPublisherProperties(
        @NotBlank
        String topic,
        @NotNull
        Duration ackTimeout
) {
    @AssertTrue(message = "Outbox ACK timeout must be positive and shorter than the lease")
    public boolean isAckTimeoutWithinLease() {
        return ackTimeout == null || (!ackTimeout.isZero() && !ackTimeout.isNegative()
                && ackTimeout.compareTo(Duration.ofSeconds(120)) < 0);
    }
}
