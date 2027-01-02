package com.netakiryosuke.member.infrastructure.security;

import com.netakiryosuke.member.application.port.MemberIdempotencyDigester;
import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.IdempotencyRecordKey;
import com.netakiryosuke.member.domain.valueobject.IdempotencyRecordKey.Operation;
import com.netakiryosuke.member.domain.valueobject.Profile;
import com.netakiryosuke.member.security.AuthenticatedIdentity;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 認可・業務検証済みの値に対する冪等照合専用。鍵の供給・世代管理・認可は行わない。
 * v1 は文字列を型タグ1・4バイトBEのUTF-8長・値、nullをタグ0、
 * 真偽値をタグ2・0/1、版をタグ3・8バイトBE、UUIDをタグ4・16バイトBE、
 * 日付をタグ5・8バイトBEのepoch dayで表現する。
 */
public final class HmacMemberRequestDigester implements MemberIdempotencyDigester {
    private static final String ALGORITHM = "HmacSHA256";
    private static final String FORMAT = "member-idempotency/v1";
    private final SecretKeySpec secretKey;

    public HmacMemberRequestDigester(byte[] secret) {
        if (secret == null || secret.length != 32) {
            throw new IllegalArgumentException("冪等照合鍵が不正です");
        }
        this.secretKey = new SecretKeySpec(secret, ALGORITHM);
    }

    @Override
    public IdempotencyRecordKey recordKey(AuthenticatedIdentity actor, Operation operation, String rawIdempotencyKey) {
        Objects.requireNonNull(operation, "冪等操作が必要です");
        if (rawIdempotencyKey == null || rawIdempotencyKey.codePointCount(0, rawIdempotencyKey.length()) < 16
                || rawIdempotencyKey.codePointCount(0, rawIdempotencyKey.length()) > 128) {
            throw new IllegalArgumentException("冪等照合入力が不正です");
        }
        String actorScopeHash = finish(start(actor, "ACTOR"));
        Mac keyMac = start(actor, "KEY");
        appendString(keyMac, operation.name());
        appendString(keyMac, rawIdempotencyKey);
        return new IdempotencyRecordKey(actorScopeHash, operation, finish(keyMac));
    }

    @Override
    public String register(AuthenticatedIdentity actor, Consent consent) {
        Mac mac = start(actor, Operation.REGISTER);
        appendString(mac, "PROVISIONAL");
        appendRegistrationConsent(mac, consent);
        return finish(mac);
    }

    @Override
    public String register(AuthenticatedIdentity actor, Consent consent, Profile profile) {
        Mac mac = start(actor, Operation.REGISTER);
        appendString(mac, "FULL");
        appendRegistrationConsent(mac, consent);
        appendProfile(mac, profile, true);
        return finish(mac);
    }

    @Override
    public String promote(AuthenticatedIdentity actor, Member.Full member, long expectedVersion) {
        Mac mac = start(actor, Operation.PROMOTE);
        appendTarget(mac, member.id(), expectedVersion);
        appendProfile(mac, member.profile(), true);
        return finish(mac);
    }

    @Override
    public String update(AuthenticatedIdentity actor, Member member, long expectedVersion) {
        Mac mac = start(actor, Operation.UPDATE);
        appendTarget(mac, member.id(), expectedVersion);
        switch (member) {
            case Member.Provisional provisional -> {
                appendString(mac, "PROVISIONAL");
                appendMarketing(mac, provisional.registrationConsent());
            }
            case Member.Full full -> {
                appendString(mac, "FULL");
                appendMarketing(mac, full.registrationConsent());
                appendProfile(mac, full.profile(), false);
            }
            case Member.Withdrawn withdrawn -> throw new IllegalArgumentException("退会済みの会員は変更できません");
        }
        return finish(mac);
    }

    private Mac start(AuthenticatedIdentity actor, Operation operation) {
        Mac mac = start(actor, "REQUEST");
        appendString(mac, operation.name());
        return mac;
    }

    private Mac start(AuthenticatedIdentity actor, String purpose) {
        Objects.requireNonNull(actor, "認証主体が必要です");
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(secretKey);
            appendString(mac, FORMAT);
            appendString(mac, purpose);
            appendString(mac, actor.issuer());
            appendString(mac, actor.subject());
            return mac;
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("冪等要求照合を利用できません", exception);
        }
    }

    private static void appendRegistrationConsent(Mac mac, Consent consent) {
        appendString(mac, consent.termsVersion());
        appendMarketing(mac, consent);
    }

    private static void appendMarketing(Mac mac, Consent consent) {
        appendBoolean(mac, consent.newsletter());
        appendBoolean(mac, consent.directMail());
    }

    private static void appendProfile(Mac mac, Profile profile, boolean includeBirthDate) {
        appendString(mac, profile.name());
        appendString(mac, profile.kana());
        if (includeBirthDate) {
            mac.update((byte) 5);
            appendLong(mac, profile.birthDate().toEpochDay());
        }
        appendString(mac, profile.phone());
        appendString(mac, profile.address());
        appendString(mac, profile.gender());
    }

    private static void appendTarget(Mac mac, UUID memberId, long expectedVersion) {
        if (expectedVersion < 0) {
            throw new IllegalArgumentException("元の会員版が不正です");
        }
        mac.update((byte) 4);
        appendLong(mac, memberId.getMostSignificantBits());
        appendLong(mac, memberId.getLeastSignificantBits());
        mac.update((byte) 3);
        appendLong(mac, expectedVersion);
    }

    private static void appendLong(Mac mac, long value) {
        mac.update(ByteBuffer.allocate(Long.BYTES).putLong(value).array());
    }

    private static void appendBoolean(Mac mac, boolean value) {
        mac.update((byte) 2);
        mac.update((byte) (value ? 1 : 0));
    }

    private static void appendString(Mac mac, String value) {
        if (value == null) {
            mac.update((byte) 0);
            return;
        }
        if (value.codePoints().anyMatch(codePoint -> codePoint == 0
                || codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE)) {
            throw new IllegalArgumentException("冪等照合入力が不正です");
        }
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        try {
            mac.update((byte) 1);
            mac.update(ByteBuffer.allocate(Integer.BYTES).putInt(encoded.length).array());
            mac.update(encoded);
        } finally {
            Arrays.fill(encoded, (byte) 0);
        }
    }

    private static String finish(Mac mac) {
        return HexFormat.of().formatHex(mac.doFinal());
    }

    @Override
    public String toString() {
        return "HmacMemberRequestDigester[redacted]";
    }
}
