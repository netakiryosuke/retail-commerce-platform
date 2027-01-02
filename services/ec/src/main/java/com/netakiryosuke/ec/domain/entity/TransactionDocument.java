package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.validation.CodePointLength;
import com.netakiryosuke.ec.domain.validation.DomainValidator;
import com.netakiryosuke.ec.domain.valueobject.DocumentContentFingerprint;
import com.netakiryosuke.ec.domain.valueobject.ReceiptSnapshot;
import com.netakiryosuke.ec.domain.valueobject.TransactionDocumentKind;
import com.netakiryosuke.ec.domain.valueobject.TransactionDocumentSource;
import com.netakiryosuke.ec.domain.valueobject.TransactionDocumentState;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

public record TransactionDocument(
        @NotNull
        UUID id,
        @NotNull
        @CodePointLength(min = 1, max = 64)
        String documentNumber,
        @NotNull
        @Valid
        TransactionDocumentSource source,
        @NotNull
        @Valid
        ReceiptSnapshot frozenPayload,
        @NotNull
        TransactionDocumentState state,
        @NotNull
        @CodePointLength(min = 1, max = 256)
        String storageKey,
        @Valid
        DocumentContentFingerprint fingerprint,
        Instant generatedAt,
        @NotNull
        LocalDate retentionUntil
) {
    public TransactionDocument(UUID id, String documentNumber, TransactionDocumentSource source,
            ReceiptSnapshot frozenPayload, TransactionDocumentState state, String storageKey,
            DocumentContentFingerprint fingerprint, Instant generatedAt, LocalDate retentionUntil) {
        this.id = id;
        this.documentNumber = documentNumber;
        this.source = source;
        this.frozenPayload = frozenPayload;
        this.state = state;
        this.storageKey = storageKey;
        this.fingerprint = fingerprint;
        this.generatedAt = generatedAt;
        this.retentionUntil = retentionUntil;
        DomainValidator.validate(this);
        boolean ready = state == TransactionDocumentState.READY;
        if (source.kind() != TransactionDocumentKind.ORIGINAL_RECEIPT
                || !source.orderId().equals(frozenPayload.orderId())
                || documentNumber.isBlank() || !Objects.equals(storageKey, storageKeyFor(id)) || ready != (fingerprint != null)
                || ready != (generatedAt != null) || retentionUntil.isBefore(frozenPayload.transactionDate())
                || (generatedAt != null && generatedAt.isBefore(frozenPayload.issuedAt()))) {
            throw new IllegalArgumentException("Receipt document state or source conflicts");
        }
    }

    public static TransactionDocument prepare(UUID id, String documentNumber, ReceiptSnapshot frozenPayload,
            LocalDate retentionUntil) {
        if (id == null || id.version() != 7 || id.variant() != 2 || frozenPayload == null) {
            throw new IllegalArgumentException("Receipt requires a new identifier");
        }
        return new TransactionDocument(id, documentNumber, new TransactionDocumentSource(frozenPayload.orderId(),
                null, TransactionDocumentKind.ORIGINAL_RECEIPT), frozenPayload, TransactionDocumentState.PENDING,
                storageKeyFor(id), null, null, retentionUntil);
    }

    private static String storageKeyFor(UUID id) {
        return "receipts/" + id + ".pdf";
    }

    public long sourceVersion() {
        return frozenPayload.shipmentVersion();
    }

    public TransactionDocument markFailed() {
        if (state == TransactionDocumentState.READY) {
            throw new IllegalStateException("Ready receipt cannot be changed");
        }
        return new TransactionDocument(id, documentNumber, source, frozenPayload, TransactionDocumentState.FAILED,
                storageKey, null, null, retentionUntil);
    }

    public TransactionDocument markReady(DocumentContentFingerprint expectedFingerprint,
            DocumentContentFingerprint storedFingerprint, Instant storedAt) {
        if (expectedFingerprint == null || !expectedFingerprint.equals(storedFingerprint) || storedAt == null) {
            throw new IllegalArgumentException("Stored receipt does not match generated content");
        }
        if (state == TransactionDocumentState.READY) {
            if (!fingerprint.equals(storedFingerprint)) {
                throw new IllegalStateException("Stored receipt content conflicts with original");
            }
            return this;
        }
        return new TransactionDocument(id, documentNumber, source, frozenPayload, TransactionDocumentState.READY,
                storageKey, storedFingerprint, storedAt, retentionUntil);
    }

    public boolean matchesOriginal(byte[] content) {
        return state == TransactionDocumentState.READY && fingerprint.matches(content);
    }

    @Override
    public String toString() {
        return "TransactionDocument[redacted]";
    }
}
