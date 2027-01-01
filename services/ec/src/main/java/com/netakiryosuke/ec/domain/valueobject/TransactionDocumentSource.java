package com.netakiryosuke.ec.domain.valueobject;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record TransactionDocumentSource(
        @NotNull
        UUID orderId,
        UUID returnId,
        @NotNull
        TransactionDocumentKind kind
) {
    public TransactionDocumentSource(UUID orderId, UUID returnId, TransactionDocumentKind kind) {
        this.orderId = orderId;
        this.returnId = returnId;
        this.kind = kind;
        DomainValidator.validate(this);
        if ((kind == TransactionDocumentKind.ORIGINAL_RECEIPT && returnId != null)
                || (kind == TransactionDocumentKind.REFUND_STATEMENT && returnId == null)) {
            throw new IllegalArgumentException("Transaction document source conflicts with document kind");
        }
    }
}
