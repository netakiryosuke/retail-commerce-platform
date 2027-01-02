package com.netakiryosuke.productmaster.application.idempotency;

import com.netakiryosuke.productmaster.application.port.MutationDigestKeys;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.SecretKey;

/**
 * 各UCの型付き正準入力を、その要求で指定された鍵版のみで照合する。
 * 正準化規則と鍵供給方法はこの計算責務に含めない。
 */
public final class HmacMutationRequestDigest implements MutationIdempotency.RequestDigest {
    private final MutationDigestKeys mutationDigestKeys;
    private final byte[] canonicalInput;

    public HmacMutationRequestDigest(MutationDigestKeys mutationDigestKeys, byte[] canonicalInput) {
        if (mutationDigestKeys == null || canonicalInput == null || canonicalInput.length == 0) {
            throw new IllegalArgumentException("Mutation digest input is unavailable");
        }
        this.mutationDigestKeys = mutationDigestKeys;
        this.canonicalInput = canonicalInput.clone();
    }

    @Override
    public String currentKeyVersion() {
        String keyVersion;
        try {
            keyVersion = mutationDigestKeys.currentKeyVersion();
        } catch (RuntimeException exception) {
            throw unavailable();
        }
        requireKeyVersion(keyVersion);
        return keyVersion;
    }

    @Override
    public String digestFor(String keyVersion) {
        requireKeyVersion(keyVersion);
        try {
            SecretKey key = mutationDigestKeys.keyFor(keyVersion);
            if (key == null) {
                throw unavailable();
            }
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(canonicalInput));
        } catch (GeneralSecurityException | RuntimeException exception) {
            throw unavailable();
        }
    }

    private static void requireKeyVersion(String keyVersion) {
        if (keyVersion == null || !keyVersion.matches("[A-Za-z0-9_-]{1,64}")) {
            throw unavailable();
        }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("Mutation digest is unavailable");
    }

    @Override
    public String toString() {
        return "HmacMutationRequestDigest[redacted]";
    }
}
