package com.netakiryosuke.mockpsp.infrastructure.security;

import com.netakiryosuke.mockpsp.application.port.PspOperationDigester;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.IdempotencyKey;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

public final class HmacPspOperationDigester implements PspOperationDigester {
    private static final String FORMAT = "psp-operation/v1";
    private final PspOperationKey operationKey;

    public HmacPspOperationDigester(byte[] secret) {
        this.operationKey = new PspOperationKey(secret);
    }

    @Override
    public OperationDigest keyHash(String merchantId, PspOperationType operation, IdempotencyKey idempotencyKey) {
        return digest(encodeKey(merchantId, operation, idempotencyKey));
    }

    @Override
    public OperationDigest voidInputHash(String merchantId, AuthorizationId authorizationId) {
        return digest(encodeVoidInput(merchantId, authorizationId));
    }

    static byte[] encodeKey(String merchantId, PspOperationType operation, IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(idempotencyKey, "Idempotency key is required");
        ByteArrayOutputStream bytes = prefix("KEY", merchantId, operation);
        appendString(bytes, idempotencyKey.value());
        return bytes.toByteArray();
    }

    static byte[] encodeVoidInput(String merchantId, AuthorizationId authorizationId) {
        Objects.requireNonNull(authorizationId, "Authorization ID is required");
        ByteArrayOutputStream bytes = prefix("INPUT", merchantId, PspOperationType.VOID);
        UUID id = authorizationId.value();
        bytes.writeBytes(ByteBuffer.allocate(16).putLong(id.getMostSignificantBits())
                .putLong(id.getLeastSignificantBits()).array());
        return bytes.toByteArray();
    }

    private static ByteArrayOutputStream prefix(String label, String merchantId, PspOperationType operation) {
        if (merchantId == null || merchantId.isBlank() || merchantId.codePointCount(0, merchantId.length()) > 128) {
            throw new IllegalArgumentException("Invalid PSP merchant identifier");
        }
        Objects.requireNonNull(operation, "PSP operation is required");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        appendString(bytes, FORMAT);
        appendString(bytes, label);
        appendString(bytes, merchantId);
        appendString(bytes, operation.name());
        return bytes;
    }

    private static void appendString(ByteArrayOutputStream bytes, String value) {
        if (value.codePoints().anyMatch(codePoint -> codePoint == 0
                || codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE)) {
            throw new IllegalArgumentException("Invalid PSP operation digest input");
        }
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        bytes.writeBytes(ByteBuffer.allocate(Integer.BYTES).putInt(encoded.length).array());
        bytes.writeBytes(encoded);
    }

    private OperationDigest digest(byte[] input) {
        return new OperationDigest(HexFormat.of().formatHex(operationKey.digest(input)));
    }

    @Override
    public String toString() {
        return "HmacPspOperationDigester[redacted]";
    }
}
