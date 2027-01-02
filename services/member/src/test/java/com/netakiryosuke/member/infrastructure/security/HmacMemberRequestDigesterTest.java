package com.netakiryosuke.member.infrastructure.security;

import com.netakiryosuke.member.application.port.MemberIdempotencyDigester;
import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.IdempotencyRecordKey;
import com.netakiryosuke.member.domain.valueobject.IdempotencyRecordKey.Operation;
import com.netakiryosuke.member.domain.valueobject.Profile;
import com.netakiryosuke.member.security.AuthenticatedIdentity;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HmacMemberRequestDigesterTest {
    private static final AuthenticatedIdentity ACTOR = new AuthenticatedIdentity("issuer", "subject");
    private static final Instant ACCEPTED_AT = Instant.parse("2027-01-01T00:00:00Z");
    private static final Consent CONSENT = new Consent("terms1", ACCEPTED_AT);
    private static final LocalDate DOB = LocalDate.of(2000, 1, 2);
    private static final Profile PROFILE = new Profile("試験😀", "テスト", DOB, "012345", "住所", null);
    private static final UUID ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID CODE = UUID.fromString("22222222-2222-4222-8222-222222222222");

    @Test
    @DisplayName("独立計算した固定ベクトルと登録・昇格・更新の照合値が一致する")
    void matchesGoldenVectors() {
        // Given
        HmacMemberRequestDigester digester = digester();
        Member.Full full = new Member.Full(ID, CODE, 7, CONSENT, PROFILE);

        // When
        String provisional = digester.register(ACTOR, CONSENT);
        String registered = digester.register(ACTOR, CONSENT, PROFILE);
        String promoted = digester.promote(ACTOR, full, 7);
        String updated = digester.update(ACTOR, full, 7);
        String provisionalUpdated = digester.update(ACTOR, new Member.Provisional(ID, CODE, 7, CONSENT), 7);

        // Then
        Assertions.assertThat(provisional).isEqualTo("8d86287f5ace720d3559e1b5651773a213495279c059adb6463975245141aa11");
        Assertions.assertThat(registered).isEqualTo("0d43e29d8d0f7957fb86ca982faada2c342b77ef6b5b335ced949d03570daeb5");
        Assertions.assertThat(promoted).isEqualTo("67a62c77a0f7a11db9aa505f87bd45288acbd2ac24190b554c4008206488fb48");
        Assertions.assertThat(updated).isEqualTo("3cb50a66f8b472365b1e5ee972caaf2ad6ca65cc37a37ff8c977485c4c176778");
        Assertions.assertThat(provisionalUpdated).isEqualTo("bece3ec74facd4bda0d4d29827540685cc16bce103b950bda8400153b2dd2e8c");
    }

    @Test
    @DisplayName("登録では既存の正規化を尊重し受理時刻を照合に含めない")
    void registrationUsesNormalizedBusinessValues() {
        // Given
        HmacMemberRequestDigester digester = digester();
        Consent sameConsent = new Consent("terms1", ACCEPTED_AT.plusSeconds(1), false, false);
        Profile sameProfile = new Profile("試験😀", "テスト", DOB, "012345", "住所", "　");

        // When
        String digest = digester.register(ACTOR, CONSENT, PROFILE);

        // Then
        Assertions.assertThat(digester.register(ACTOR, sameConsent, sameProfile)).isEqualTo(digest);
        Assertions.assertThat(digester.register(ACTOR, CONSENT)).isNotEqualTo(digest);
        Assertions.assertThat(digester.register(ACTOR, new Consent("terms2", ACCEPTED_AT), PROFILE)).isNotEqualTo(digest);
        Assertions.assertThat(digester.register(ACTOR, new Consent("terms1", ACCEPTED_AT, true, false), PROFILE))
                .isNotEqualTo(digest);
        Assertions.assertThat(digester.register(ACTOR, new Consent("terms1", ACCEPTED_AT, false, true), PROFILE))
                .isNotEqualTo(digest);
        Assertions.assertThat(digester.register(ACTOR, CONSENT,
                new Profile("試験😀", "テスト", DOB.plusDays(1), "012345", "住所", null))).isNotEqualTo(digest);
    }

    @Test
    @DisplayName("昇格は元の期待版と対象と必須プロフィールのみを業務照合に含める")
    void promotionUsesOriginalVersionAndProfile() {
        // Given
        HmacMemberRequestDigester digester = digester();
        Member.Full original = new Member.Full(ID, CODE, 7, CONSENT, PROFILE);
        Consent ignoredConsent = new Consent("other", ACCEPTED_AT.plusSeconds(1), true, true);
        Member.Full replay = new Member.Full(ID, UUID.randomUUID(), 8, ignoredConsent, PROFILE);

        // When
        String digest = digester.promote(ACTOR, original, 7);

        // Then
        Assertions.assertThat(digester.promote(ACTOR, replay, 7)).isEqualTo(digest);
        Assertions.assertThat(digester.promote(ACTOR, replay, 8)).isNotEqualTo(digest);
        Assertions.assertThat(digester.promote(ACTOR, new Member.Full(UUID.randomUUID(), CODE, 7, CONSENT, PROFILE), 7))
                .isNotEqualTo(digest);
        Assertions.assertThat(digester.promote(ACTOR, new Member.Full(ID, CODE, 7, CONSENT,
                new Profile("試験😀", "テスト", DOB.plusDays(1), "012345", "住所", null)), 7))
                .isNotEqualTo(digest);
    }

    @Test
    @DisplayName("更新は完成候補の全編集可能属性と元の期待版を照合し不変属性と候補版を含めない")
    void updateHashesEditableFieldsOnly() {
        // Given
        HmacMemberRequestDigester digester = digester();
        Member.Full original = new Member.Full(ID, CODE, 7, CONSENT, PROFILE);
        Member.Full differentImmutableFields = new Member.Full(ID, UUID.randomUUID(), 8,
                new Consent("other", ACCEPTED_AT.plusSeconds(1)), new Profile("試験😀", "テスト",
                DOB.plusDays(1), "012345", "住所", null));

        // When
        String digest = digester.update(ACTOR, original, 7);

        // Then
        Assertions.assertThat(digester.update(ACTOR, differentImmutableFields, 7)).isEqualTo(digest);
        Assertions.assertThat(digester.update(ACTOR, differentImmutableFields, 8)).isNotEqualTo(digest);
        Assertions.assertThat(digester.update(ACTOR, new Member.Provisional(ID, CODE, 7, CONSENT), 7)).isNotEqualTo(digest);
        Assertions.assertThat(digester.update(ACTOR, new Member.Full(UUID.randomUUID(), CODE, 7, CONSENT, PROFILE), 7))
                .isNotEqualTo(digest);
        Assertions.assertThat(digester.update(ACTOR, new Member.Full(ID, CODE, 7,
                new Consent("terms1", ACCEPTED_AT, true, false), PROFILE), 7)).isNotEqualTo(digest);
        Assertions.assertThat(digester.update(ACTOR, new Member.Full(ID, CODE, 7,
                new Consent("terms1", ACCEPTED_AT, false, true), PROFILE), 7)).isNotEqualTo(digest);
        for (Profile changed : Arrays.asList(
                new Profile("試験😀 ", "テスト", DOB, "012345", "住所", null),
                new Profile("試験😀", "てすと", DOB, "012345", "住所", null),
                new Profile("試験😀", "テスト", DOB, "12345", "住所", null),
                new Profile("試験😀", "テスト", DOB, "012345", "住所 ", null),
                new Profile("試験😀", "テスト", DOB, "012345", "住所", "回答"))) {
            Assertions.assertThat(digester.update(ACTOR, new Member.Full(ID, CODE, 7, CONSENT, changed), 7))
                    .isNotEqualTo(digest);
        }
    }

    @Test
    @DisplayName("主体と区切りと鍵が異なる要求を混同しない")
    void separatesActorFieldsAndSecret() {
        // Given
        HmacMemberRequestDigester digester = digester();
        AuthenticatedIdentity first = new AuthenticatedIdentity("ab", "c");
        AuthenticatedIdentity second = new AuthenticatedIdentity("a", "bc");
        byte[] secret = new byte[32];
        HmacMemberRequestDigester another = new HmacMemberRequestDigester(secret);

        // When
        String digest = digester.register(first, CONSENT, PROFILE);
        String other = another.register(first, CONSENT, PROFILE);
        secret[0] = 1;

        // Then
        Assertions.assertThat(digester.register(second, CONSENT, PROFILE)).isNotEqualTo(digest);
        Assertions.assertThat(digester.register(new AuthenticatedIdentity("ab", "d"), CONSENT, PROFILE)).isNotEqualTo(digest);
        Assertions.assertThat(other).isNotEqualTo(digest);
        Assertions.assertThat(another.register(first, CONSENT, PROFILE)).isEqualTo(other);
        Assertions.assertThat(another.toString()).isEqualTo("HmacMemberRequestDigester[redacted]");
    }

    @Test
    @DisplayName("不正鍵・負の元期待版・不正UTF-8主体を秘匿したまま拒否する")
    void rejectsInvalidInputsSafely() {
        // Given
        HmacMemberRequestDigester digester = digester();
        Member.Provisional member = new Member.Provisional(ID, CODE, 7, CONSENT);
        AuthenticatedIdentity invalid = new AuthenticatedIdentity("issuer", "private\uD800");
        AuthenticatedIdentity invalidLowSurrogate = new AuthenticatedIdentity("issuer", "private\uDC00");
        AuthenticatedIdentity invalidNul = new AuthenticatedIdentity("issuer", "private\0");

        // When
        // Then
        Assertions.assertThatThrownBy(() -> new HmacMemberRequestDigester(null))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("冪等照合鍵が不正です");
        Assertions.assertThatThrownBy(() -> new HmacMemberRequestDigester(new byte[33]))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("冪等照合鍵が不正です");
        Assertions.assertThatThrownBy(() -> new HmacMemberRequestDigester(new byte[31]))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("冪等照合鍵が不正です");
        Assertions.assertThatThrownBy(() -> digester.update(ACTOR, member, -1))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("元の会員版が不正です");
        Assertions.assertThatThrownBy(() -> digester.register(invalidLowSurrogate, CONSENT))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("冪等照合入力が不正です");
        Assertions.assertThatThrownBy(() -> digester.register(invalidNul, CONSENT))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("冪等照合入力が不正です");
        Assertions.assertThatThrownBy(() -> digester.register(invalid, CONSENT))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("冪等照合入力が不正です");
    }

    @Test
    @DisplayName("主体および操作キーの固定ベクトルと用途分離を確認する")
    void recordKeyMatchesGoldenVectors() {
        // Given
        MemberIdempotencyDigester digester = digester();
        String rawIdempotencyKey = "AbCd0123456789😀!";

        // When
        IdempotencyRecordKey registered = digester.recordKey(ACTOR, Operation.REGISTER, rawIdempotencyKey);
        IdempotencyRecordKey promoted = digester.recordKey(ACTOR, Operation.PROMOTE, rawIdempotencyKey);
        IdempotencyRecordKey updated = digester.recordKey(ACTOR, Operation.UPDATE, rawIdempotencyKey);

        // Then
        Assertions.assertThat(registered.actorScopeHash())
                .isEqualTo("705466efb4737ad94d4fbe9a132af188e1f4042e793c70602dba750d417e635d");
        Assertions.assertThat(registered.keyHash())
                .isEqualTo("793e94253966c2e7b310b2d775523787b5df077713789dbee42ae3afe9cebb78");
        Assertions.assertThat(registered.operation()).isEqualTo(Operation.REGISTER);
        Assertions.assertThat(promoted.actorScopeHash()).isEqualTo(registered.actorScopeHash());
        Assertions.assertThat(updated.actorScopeHash()).isEqualTo(registered.actorScopeHash());
        Assertions.assertThat(Arrays.asList(registered.keyHash(), promoted.keyHash(), updated.keyHash(),
                registered.actorScopeHash(), digester.register(ACTOR, CONSENT))).doesNotHaveDuplicates();
        Assertions.assertThat(registered.toString()).isEqualTo("IdempotencyRecordKey[redacted]");
    }

    @Test
    @DisplayName("主体のissuerとsubject、操作キーの生値、秘密鍵の違いを区別する")
    void separatesRecordKeyInputs() {
        // Given
        MemberIdempotencyDigester digester = digester();
        String rawIdempotencyKey = "abcdefghijklmnop";
        AuthenticatedIdentity actor = new AuthenticatedIdentity("ab", "c");

        // When
        IdempotencyRecordKey key = digester.recordKey(actor, Operation.UPDATE, rawIdempotencyKey);

        // Then
        Assertions.assertThat(digester.recordKey(actor, Operation.UPDATE, rawIdempotencyKey)).isEqualTo(key);
        for (AuthenticatedIdentity other : Arrays.asList(new AuthenticatedIdentity("a", "bc"),
                new AuthenticatedIdentity("ab", "d"), new AuthenticatedIdentity("AB", "c"))) {
            IdempotencyRecordKey otherKey = digester.recordKey(other, Operation.UPDATE, rawIdempotencyKey);
            Assertions.assertThat(otherKey.actorScopeHash()).isNotEqualTo(key.actorScopeHash());
            Assertions.assertThat(otherKey.keyHash()).isNotEqualTo(key.keyHash());
        }
        for (String rawOtherKey : Arrays.asList(" abcdefghijklmnop", "abcdefghijklmnop ", "Abcdefghijklmnop")) {
            IdempotencyRecordKey otherKey = digester.recordKey(actor, Operation.UPDATE, rawOtherKey);
            Assertions.assertThat(otherKey.actorScopeHash()).isEqualTo(key.actorScopeHash());
            Assertions.assertThat(otherKey.keyHash()).isNotEqualTo(key.keyHash());
        }
        IdempotencyRecordKey otherSecret = new HmacMemberRequestDigester(new byte[32])
                .recordKey(actor, Operation.UPDATE, rawIdempotencyKey);
        Assertions.assertThat(otherSecret.actorScopeHash()).isNotEqualTo(key.actorScopeHash());
        Assertions.assertThat(otherSecret.keyHash()).isNotEqualTo(key.keyHash());
    }

    @Test
    @DisplayName("対象会員や元版が変わっても同じ主体・操作・キーは同じ記録を指し要求照合値は異なる")
    void recordKeyDoesNotIncludeTargetOrVersion() {
        // Given
        MemberIdempotencyDigester digester = digester();
        Member.Provisional first = new Member.Provisional(ID, CODE, 7, CONSENT);
        Member.Provisional second = new Member.Provisional(UUID.randomUUID(), CODE, 7, CONSENT);
        String rawIdempotencyKey = "abcdefghijklmnop";

        // When
        IdempotencyRecordKey recordKey = digester.recordKey(ACTOR, Operation.UPDATE, rawIdempotencyKey);
        String firstDigest = digester.update(ACTOR, first, 7);

        // Then
        Assertions.assertThat(digester.recordKey(ACTOR, Operation.UPDATE, rawIdempotencyKey)).isEqualTo(recordKey);
        Assertions.assertThat(digester.update(ACTOR, second, 7)).isNotEqualTo(firstDigest);
        Assertions.assertThat(digester.update(ACTOR, first, 8)).isNotEqualTo(firstDigest);
    }

    @Test
    @DisplayName("長さやUTF-8表現が不正な操作キーを秘匿して拒否する")
    void rejectsInvalidRecordKeyInputs() {
        // Given
        MemberIdempotencyDigester digester = digester();
        String rawIdempotencyKey = "abcdefghijklmnop";

        // When
        IdempotencyRecordKey boundaryKey = digester.recordKey(ACTOR, Operation.PROMOTE, "😀".repeat(128));

        // Then
        Assertions.assertThat(boundaryKey.keyHash()).hasSize(64);
        for (String invalid : Arrays.asList(null, "a".repeat(15), "a".repeat(129),
                "😀".repeat(129), rawIdempotencyKey + "\0", rawIdempotencyKey + "\uD800",
                rawIdempotencyKey + "\uDC00")) {
            Assertions.assertThatThrownBy(() -> digester.recordKey(ACTOR, Operation.PROMOTE, invalid))
                    .isInstanceOf(IllegalArgumentException.class).hasMessage("冪等照合入力が不正です");
        }
        Assertions.assertThatThrownBy(() -> digester.recordKey(new AuthenticatedIdentity("issuer", "private\0"),
                Operation.UPDATE, rawIdempotencyKey)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("冪等照合入力が不正です");
        Assertions.assertThatThrownBy(() -> digester.recordKey(ACTOR, null, rawIdempotencyKey))
                .isInstanceOf(NullPointerException.class).hasMessage("冪等操作が必要です");
    }

    private static HmacMemberRequestDigester digester() {
        byte[] secret = new byte[32];
        for (int index = 0; index < secret.length; index++) {
            secret[index] = (byte) index;
        }
        return new HmacMemberRequestDigester(secret);
    }

    @Test
    @DisplayName("退会済み会員から更新の冪等照合値を生成しない")
    void rejectsWithdrawnUpdate() {
        // Given
        HmacMemberRequestDigester digester = digester();
        Member.Withdrawn withdrawn = new Member.Provisional(ID, CODE, 7, CONSENT).withdraw(7, ACCEPTED_AT);

        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> digester.update(ACTOR, withdrawn, 7));
    }

}
