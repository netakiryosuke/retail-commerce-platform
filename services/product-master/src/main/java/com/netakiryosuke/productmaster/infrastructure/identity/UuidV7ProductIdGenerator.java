package com.netakiryosuke.productmaster.infrastructure.identity;

import com.github.f4b6a3.uuid.UuidCreator;
import com.netakiryosuke.productmaster.application.port.ProductIdGenerator;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public final class UuidV7ProductIdGenerator implements ProductIdGenerator {
    @Override
    public UUID generate(Instant occurredAt) {
        return UuidCreator.getTimeOrderedEpoch(Objects.requireNonNull(occurredAt));
    }
}
