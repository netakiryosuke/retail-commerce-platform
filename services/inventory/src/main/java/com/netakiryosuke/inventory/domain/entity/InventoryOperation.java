package com.netakiryosuke.inventory.domain.entity;

import com.netakiryosuke.inventory.domain.validation.DomainValidator;
import com.netakiryosuke.inventory.domain.valueobject.InventoryOperationKind;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.util.UUID;

public record InventoryOperation(
        @NotNull String clientScope,
        @NotNull InventoryOperationKind operation,
        @NotNull @Pattern(regexp = "[0-9a-f]{64}") String keyHash,
        @NotNull @Pattern(regexp = "[0-9a-f]{64}") String inputHash,
        @NotNull UUID resultRef,
        @NotNull Instant completedAt
) {
    public InventoryOperation(String clientScope, InventoryOperationKind operation, String keyHash,
            String inputHash, UUID resultRef, Instant completedAt) {
        this.clientScope = clientScope;
        this.operation = operation;
        this.keyHash = keyHash;
        this.inputHash = inputHash;
        this.resultRef = resultRef;
        this.completedAt = completedAt;
        DomainValidator.validate(this);
        if (!"ec-inventory".equals(clientScope) || completedAt.getNano() % 1_000 != 0) {
            throw new IllegalArgumentException("Invalid inventory operation");
        }
    }

    public void verifyInput(String digest) {
        if (!inputHash.equals(digest)) {
            throw new IllegalStateException("Inventory operation idempotency conflict");
        }
    }
}
