package com.netakiryosuke.mockpsp.infrastructure.security;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class PspOperationKey {
    private static final String ALGORITHM = "HmacSHA256";
    private static final String CONTINUITY_FORMAT = "psp-operation-key-continuity/v1";
    private final SecretKeySpec secretKey;

    public PspOperationKey(byte[] secret) {
        if (secret == null || secret.length != 32) {
            throw new IllegalArgumentException("Invalid PSP operation digest key");
        }
        this.secretKey = new SecretKeySpec(secret, ALGORITHM);
    }

    /**
     * 永続化形式とは独立した固定証跡。format、割当ID、鍵版のUTF-8バイト列を
     * それぞれ4byte big-endian長で前置し、専用鍵によるHMAC-SHA256を小文字hexで返す。
     */
    public String continuityEvidence(String assignmentId, String keyVersion) {
        byte[] format = CONTINUITY_FORMAT.getBytes(StandardCharsets.UTF_8);
        byte[] assignment = identifierBytes(assignmentId);
        byte[] version = identifierBytes(keyVersion);
        byte[] input = ByteBuffer.allocate(3 * Integer.BYTES + format.length + assignment.length + version.length)
                .putInt(format.length).put(format)
                .putInt(assignment.length).put(assignment)
                .putInt(version.length).put(version).array();
        return HexFormat.of().formatHex(digest(input));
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

    private static byte[] identifierBytes(String identifier) {
        if (!validIdentifier(identifier)) {
            throw new IllegalArgumentException("Invalid PSP operation key continuity identifier");
        }
        return identifier.getBytes(StandardCharsets.UTF_8);
    }

    private static boolean validIdentifier(String identifier) {
        return identifier != null && !identifier.isBlank()
                && identifier.codePoints().noneMatch(codePoint -> codePoint == 0
                        || codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE);
    }

    byte[] digest(byte[] input) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(secretKey);
            return mac.doFinal(input);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("PSP operation digest unavailable");
        } finally {
            Arrays.fill(input, (byte) 0);
        }
    }

    @Override
    public String toString() {
        return "PspOperationKey[redacted]";
    }
}
