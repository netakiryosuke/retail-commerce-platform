package com.netakiryosuke.ec.domain.valueobject;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public record DocumentContentFingerprint(
        @NotNull
        @Pattern(regexp = "^[0-9a-f]{64}$")
        String sha256,
        @Positive
        long byteSize
) {
    public DocumentContentFingerprint(String sha256, long byteSize) {
        this.sha256 = sha256;
        this.byteSize = byteSize;
        DomainValidator.validate(this);
    }

    public static DocumentContentFingerprint fromBytes(byte[] content) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("証憑の内容がありません");
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content);
            return new DocumentContentFingerprint(HexFormat.of().formatHex(digest), content.length);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256を利用できません", exception);
        }
    }

    /**
     * 保存済みの原本とのバイト一致を照合する。PDF形式の適合性や取得認可は判定しない。
     */
    public boolean matches(byte[] content) {
        return content != null && content.length == byteSize && equals(fromBytes(content));
    }
}
