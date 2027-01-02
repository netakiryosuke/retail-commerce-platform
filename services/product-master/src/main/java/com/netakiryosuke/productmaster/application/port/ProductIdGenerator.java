package com.netakiryosuke.productmaster.application.port;

import java.time.Instant;
import java.util.UUID;

public interface ProductIdGenerator {
    UUID generate(Instant occurredAt);
}
