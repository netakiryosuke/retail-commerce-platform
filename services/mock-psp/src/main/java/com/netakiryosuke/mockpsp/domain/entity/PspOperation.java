package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantId;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.UUID;

public record PspOperation(
    @NotNull
    @Valid
    MerchantId merchantId,
    @NotNull
    PspOperationType operation,
    @NotNull
    @Valid
    OperationDigest keyHash,
    @NotNull
    @Valid
    OperationDigest inputHash,
    @NotNull
    UUID resultId,
    @NotNull
    Instant createdAt
) {
    public PspOperation(MerchantId merchantId, PspOperationType operation, OperationDigest keyHash,
            OperationDigest inputHash, UUID resultId, Instant createdAt) {
        this.merchantId = merchantId;
        this.operation = operation;
        this.keyHash = keyHash;
        this.inputHash = inputHash;
        this.resultId = resultId;
        this.createdAt = createdAt;
        DomainValidator.validate(this);
    }

    public UUID replay(MerchantId expectedMerchantId, PspOperationType expectedOperation,
            OperationDigest expectedKeyHash, OperationDigest expectedInputHash) {
        if (!merchantId.equals(expectedMerchantId) || operation != expectedOperation
                || !keyHash.equals(expectedKeyHash)) {
            throw new IllegalArgumentException("PSP operation not found");
        }
        if (!inputHash.equals(expectedInputHash)) {
            throw new IllegalStateException("Idempotency input conflict");
        }
        return resultId;
    }

    @Override
    public String toString() {
        return "PspOperation[redacted]";
    }
}
