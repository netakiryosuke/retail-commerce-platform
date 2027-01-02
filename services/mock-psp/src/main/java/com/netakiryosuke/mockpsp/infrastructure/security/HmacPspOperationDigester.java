package com.netakiryosuke.mockpsp.infrastructure.security;

import com.netakiryosuke.mockpsp.application.port.PspOperationDigester;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.IdempotencyKey;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantRefundReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MockVerificationToken;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class HmacPspOperationDigester implements PspOperationDigester {
    private static final String ALGORITHM = "HmacSHA256";
    private static final String CONTINUITY_FORMAT = "psp-operation-key-continuity/v1";
    private static final String FORMAT = "psp-operation/v1";
    private final SecretKeySpec secretKey;

    public HmacPspOperationDigester(byte[] secret) {
        if (secret == null || secret.length != 32) {
            throw new IllegalArgumentException("Invalid PSP operation digest key");
        }
        this.secretKey = new SecretKeySpec(secret, ALGORITHM);
    }

    @Override
    public OperationDigest keyHash(String merchantId, PspOperationType operation, IdempotencyKey idempotencyKey) {
        return new OperationDigest(digest(encodeKey(merchantId, operation, idempotencyKey)));
    }

    @Override
    public OperationDigest authorizeInputHash(String merchantId, PaymentCustomerId paymentCustomerId,
            PaymentMethodId paymentMethodId, MerchantAttemptId merchantAttemptId, Money authorizationAmount,
            MockVerificationToken mockVerificationToken) {
        return new OperationDigest(digest(encodeAuthorizeInput(merchantId, paymentCustomerId, paymentMethodId,
                merchantAttemptId, authorizationAmount, mockVerificationToken)));
    }

    @Override
    public OperationDigest voidInputHash(String merchantId, AuthorizationId authorizationId) {
        return new OperationDigest(digest(encodeVoidInput(merchantId, authorizationId)));
    }

    /**
     * 永続化形式とは独立した固定証跡。format、割当ID、鍵版のUTF-8バイト列を
     * それぞれ4byte big-endian長で前置し、専用鍵によるHMAC-SHA256を小文字hexで返す。
     */
    public String continuityEvidence(String assignmentId, String keyVersion) {
        if (!validIdentifier(assignmentId) || !validIdentifier(keyVersion)) {
            throw new IllegalArgumentException("Invalid PSP operation key continuity identifier");
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        appendString(bytes, CONTINUITY_FORMAT);
        appendString(bytes, assignmentId);
        appendString(bytes, keyVersion);
        return digest(bytes.toByteArray());
    }

    public void requireContinuity(String expectedAssignmentId, String expectedKeyVersion,
            String recordedAssignmentId, String recordedKeyVersion, String recordedEvidence) {
        if (!validIdentifier(expectedAssignmentId) || !validIdentifier(expectedKeyVersion)
                || !Objects.equals(expectedAssignmentId, recordedAssignmentId)
                || !Objects.equals(expectedKeyVersion, recordedKeyVersion)
                || recordedEvidence == null || !recordedEvidence.matches("[0-9a-f]{64}")) {
            throw new IllegalStateException("PSP operation key continuity unavailable");
        }
        String expectedEvidence = continuityEvidence(expectedAssignmentId, expectedKeyVersion);
        if (!MessageDigest.isEqual(HexFormat.of().parseHex(expectedEvidence),
                HexFormat.of().parseHex(recordedEvidence))) {
            throw new IllegalStateException("PSP operation key continuity unavailable");
        }
    }

    private static boolean validIdentifier(String identifier) {
        return identifier != null && !identifier.isBlank()
                && identifier.codePoints().noneMatch(codePoint -> codePoint == 0
                        || codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE);
    }

    @Override
    public OperationDigest captureInputHash(String merchantId, AuthorizationId authorizationId, Money captureAmount) {
        return new OperationDigest(digest(encodeCaptureInput(merchantId, authorizationId, captureAmount)));
    }

    @Override
    public OperationDigest refundInputHash(String merchantId, CaptureId captureId,
            MerchantRefundReference merchantRefundReference, Money refundAmount) {
        return new OperationDigest(digest(encodeRefundInput(merchantId, captureId, merchantRefundReference, refundAmount)));
    }

    static byte[] encodeRefundInput(String merchantId, CaptureId captureId,
            MerchantRefundReference merchantRefundReference, Money refundAmount) {
        Objects.requireNonNull(captureId, "Capture ID is required");
        Objects.requireNonNull(merchantRefundReference, "Merchant refund reference is required");
        Objects.requireNonNull(refundAmount, "Refund amount is required");
        ByteArrayOutputStream bytes = prefix("INPUT", merchantId, PspOperationType.REFUND);
        appendUuid(bytes, captureId.value());
        appendUuid(bytes, merchantRefundReference.value());
        bytes.writeBytes(ByteBuffer.allocate(Long.BYTES).putLong(refundAmount.amount()).array());
        bytes.writeBytes(refundAmount.currency().name().getBytes(StandardCharsets.US_ASCII));
        return bytes.toByteArray();
    }

    static byte[] encodeKey(String merchantId, PspOperationType operation, IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(idempotencyKey, "Idempotency key is required");
        ByteArrayOutputStream bytes = prefix("KEY", merchantId, operation);
        appendString(bytes, idempotencyKey.value());
        return bytes.toByteArray();
    }

    static byte[] encodeAuthorizeInput(String merchantId, PaymentCustomerId paymentCustomerId,
            PaymentMethodId paymentMethodId, MerchantAttemptId merchantAttemptId, Money authorizationAmount,
            MockVerificationToken mockVerificationToken) {
        Objects.requireNonNull(paymentCustomerId, "Payment customer ID is required");
        Objects.requireNonNull(paymentMethodId, "Payment method ID is required");
        Objects.requireNonNull(merchantAttemptId, "Merchant attempt ID is required");
        Objects.requireNonNull(authorizationAmount, "Authorization amount is required");
        Objects.requireNonNull(mockVerificationToken, "Mock verification token is required");
        ByteArrayOutputStream bytes = prefix("INPUT", merchantId, PspOperationType.AUTHORIZE);
        appendUuid(bytes, paymentCustomerId.value());
        appendUuid(bytes, paymentMethodId.value());
        appendUuid(bytes, merchantAttemptId.value());
        bytes.writeBytes(ByteBuffer.allocate(Long.BYTES).putLong(authorizationAmount.amount()).array());
        bytes.writeBytes(authorizationAmount.currency().name().getBytes(StandardCharsets.US_ASCII));
        appendString(bytes, mockVerificationToken.value());
        return bytes.toByteArray();
    }

    static byte[] encodeVoidInput(String merchantId, AuthorizationId authorizationId) {
        Objects.requireNonNull(authorizationId, "Authorization ID is required");
        ByteArrayOutputStream bytes = prefix("INPUT", merchantId, PspOperationType.VOID);
        appendUuid(bytes, authorizationId.value());
        return bytes.toByteArray();
    }

    static byte[] encodeCaptureInput(String merchantId, AuthorizationId authorizationId, Money captureAmount) {
        Objects.requireNonNull(authorizationId, "Authorization ID is required");
        Objects.requireNonNull(captureAmount, "Capture amount is required");
        ByteArrayOutputStream bytes = prefix("INPUT", merchantId, PspOperationType.CAPTURE);
        appendUuid(bytes, authorizationId.value());
        bytes.writeBytes(ByteBuffer.allocate(Long.BYTES).putLong(captureAmount.amount()).array());
        bytes.writeBytes(captureAmount.currency().name().getBytes(StandardCharsets.US_ASCII));
        return bytes.toByteArray();
    }

    private static void appendUuid(ByteArrayOutputStream bytes, UUID id) {
        bytes.writeBytes(ByteBuffer.allocate(16).putLong(id.getMostSignificantBits())
                .putLong(id.getLeastSignificantBits()).array());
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

    private String digest(byte[] input) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(secretKey);
            return HexFormat.of().formatHex(mac.doFinal(input));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("PSP operation digest unavailable");
        } finally {
            Arrays.fill(input, (byte) 0);
        }
    }

    @Override
    public String toString() {
        return "HmacPspOperationDigester[redacted]";
    }
}
