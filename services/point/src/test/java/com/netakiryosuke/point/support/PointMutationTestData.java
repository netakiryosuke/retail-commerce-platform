package com.netakiryosuke.point.support;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointMutation;
import com.netakiryosuke.point.domain.entity.PointMutationRecord;
import com.netakiryosuke.point.domain.valueobject.PointOperationKind;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class PointMutationTestData {
    public static final Instant NOW = Instant.parse("2026-12-30T10:00:00Z");

    private PointMutationTestData() {
    }

    public static PointMutationRecord earned(PointAccount before) {
        PointMutation mutation = before.earn(10, NOW);
        return new PointMutationRecord(mutation, "operation", PointOperationKind.ORDER_SHIPPED, "business",
                UUID.randomUUID(), 2L, "a".repeat(64), "result", "actor", "reason", NOW,
                List.of(UUID.fromString("0195f8ab-1234-7000-8000-000000000001")));
    }
}
