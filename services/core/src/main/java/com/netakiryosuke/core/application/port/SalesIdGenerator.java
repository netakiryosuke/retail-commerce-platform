package com.netakiryosuke.core.application.port;

import java.time.Instant;
import java.util.UUID;

public interface SalesIdGenerator {
    UUID next(Instant generatedAt);
}
