package com.netakiryosuke.ec.infrastructure.configuration;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("ec.outbox")
public record OutboxPublisherProperties(
        String topic,
        Duration ackTimeout
) {
    public OutboxPublisherProperties {
        if (topic == null || topic.isBlank()) {
            throw new IllegalArgumentException("Outbox topic is required");
        }
        if (ackTimeout == null || ackTimeout.isZero() || ackTimeout.isNegative()
                || ackTimeout.compareTo(Duration.ofSeconds(120)) >= 0) {
            throw new IllegalArgumentException("Outbox ACK timeout must be positive and shorter than the lease");
        }
    }
}
