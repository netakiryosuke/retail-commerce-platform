package com.netakiryosuke.mockpsp.infrastructure.security;

import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.IdempotencyKey;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantRefundReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import com.netakiryosuke.mockpsp.domain.valueobject.MockVerificationToken;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HmacPspOperationDigesterTest {
    private static final String MERCHANT_ID = "fixture-merchant";
    private static final IdempotencyKey IDEMPOTENCY_KEY = new IdempotencyKey("fixture-key-123456");
    private static final AuthorizationId AUTHORIZATION_ID =
            new AuthorizationId(UUID.fromString("018f0000-0000-7000-8000-000000000001"));

    @Test
    @DisplayName("取消要求の符号化とHMACは承認済みv1固定ベクトルに一致する")
    void matchesVoidVectors() {
        // Given
        HmacPspOperationDigester digester = new HmacPspOperationDigester(syntheticKey());
        // When
        byte[] keyBytes = HmacPspOperationDigester.encodeKey(MERCHANT_ID, PspOperationType.VOID, IDEMPOTENCY_KEY);
        byte[] inputBytes = HmacPspOperationDigester.encodeVoidInput(MERCHANT_ID, AUTHORIZATION_ID);
        OperationDigest keyHash = digester.keyHash(MERCHANT_ID, PspOperationType.VOID, IDEMPOTENCY_KEY);
        OperationDigest inputHash = digester.voidInputHash(MERCHANT_ID, AUTHORIZATION_ID);
        // Then
        Assertions.assertThat(HexFormat.of().formatHex(keyBytes)).isEqualTo(
                "000000107073702d6f7065726174696f6e2f7631000000034b455900000010666978747572652d6d65726368616e7400000004564f494400000012666978747572652d6b65792d313233343536");
        Assertions.assertThat(HexFormat.of().formatHex(inputBytes)).isEqualTo(
                "000000107073702d6f7065726174696f6e2f763100000005494e50555400000010666978747572652d6d65726368616e7400000004564f4944018f0000000070008000000000000001");
        Assertions.assertThat(keyHash.value()).isEqualTo("883a93600f8fe6b014491e157ac196962c75fbbbeee531ce2a1ca8251673269d");
        Assertions.assertThat(inputHash.value()).isEqualTo("4b2bd359b4dab8d1e35309afbe7d347b18074c972fd2fb4e54e55e8104db5c3a");
    }

    @Test
    @DisplayName("共通のキー指紋は既存操作名ごとに固定ベクトルと一致する")
    void matchesOtherKeyVectors() {
        // Given
        HmacPspOperationDigester digester = new HmacPspOperationDigester(syntheticKey());
        // When
        OperationDigest authorize = digester.keyHash(MERCHANT_ID, PspOperationType.AUTHORIZE, IDEMPOTENCY_KEY);
        OperationDigest capture = digester.keyHash(MERCHANT_ID, PspOperationType.CAPTURE, IDEMPOTENCY_KEY);
        // Then
        Assertions.assertThat(authorize.value()).isEqualTo("ad4f3fdf27f8d78a96fd50572a875d05374e5d679d2565b2be649e03882816b7");
        Assertions.assertThat(capture.value()).isEqualTo("589029d8cd675ace9c80a42498c5fa17235cb1da5faa56b4ad3bd488120eab49");
    }

    @Test
    @DisplayName("用途と商店・操作・キー・元与信IDの差は個別の指紋になる")
    void separatesScopeAndInputs() {
        // Given
        HmacPspOperationDigester digester = new HmacPspOperationDigester(syntheticKey());
        IdempotencyKey otherKey = new IdempotencyKey("fixture-key-123457");
        AuthorizationId otherAuthorizationId =
                new AuthorizationId(UUID.fromString("018f0000-0000-7000-8000-000000000002"));
        // When
        OperationDigest keyHash = digester.keyHash(MERCHANT_ID, PspOperationType.VOID, IDEMPOTENCY_KEY);
        OperationDigest inputHash = digester.voidInputHash(MERCHANT_ID, AUTHORIZATION_ID);
        // Then
        Assertions.assertThat(digester.keyHash(MERCHANT_ID, PspOperationType.VOID, IDEMPOTENCY_KEY)).isEqualTo(keyHash);
        Assertions.assertThat(digester.voidInputHash(MERCHANT_ID, AUTHORIZATION_ID)).isEqualTo(inputHash);
        Assertions.assertThat(keyHash).isNotEqualTo(inputHash);
        Assertions.assertThat(digester.keyHash("another-merchant", PspOperationType.VOID, IDEMPOTENCY_KEY))
                .isNotEqualTo(keyHash);
        Assertions.assertThat(digester.keyHash(MERCHANT_ID, PspOperationType.CAPTURE, IDEMPOTENCY_KEY))
                .isNotEqualTo(keyHash);
        Assertions.assertThat(digester.keyHash(MERCHANT_ID, PspOperationType.VOID, otherKey)).isNotEqualTo(keyHash);
        Assertions.assertThat(digester.voidInputHash("another-merchant", AUTHORIZATION_ID)).isNotEqualTo(inputHash);
        Assertions.assertThat(digester.voidInputHash(MERCHANT_ID, otherAuthorizationId)).isNotEqualTo(inputHash);
    }

    @Test
    @DisplayName("補助文字はUTF-8バイト長で符号化し元の文字列を正規化しない")
    void preservesUnicodeAndByteLengths() {
        // Given
        HmacPspOperationDigester digester = new HmacPspOperationDigester(syntheticKey());
        IdempotencyKey supplementary = new IdempotencyKey("🛍".repeat(16));
        IdempotencyKey composed = new IdempotencyKey("a".repeat(16) + "é");
        IdempotencyKey decomposed = new IdempotencyKey("a".repeat(16) + "e\u0301");
        IdempotencyKey spaced = new IdempotencyKey(" " + composed.value());
        // When
        byte[] encoded = HmacPspOperationDigester.encodeKey("🛍", PspOperationType.VOID, supplementary);
        // Then
        Assertions.assertThat(HexFormat.of().formatHex(encoded)).isEqualTo(
                "000000107073702d6f7065726174696f6e2f7631000000034b455900000004f09f9b8d00000004564f494400000040"
                        + "f09f9b8d".repeat(16));
        Assertions.assertThat(digester.keyHash(MERCHANT_ID, PspOperationType.VOID, composed))
                .isNotEqualTo(digester.keyHash(MERCHANT_ID, PspOperationType.VOID, decomposed))
                .isNotEqualTo(digester.keyHash(MERCHANT_ID, PspOperationType.VOID, spaced));
        Assertions.assertThat(digester.keyHash("🛍".repeat(128), PspOperationType.VOID,
                new IdempotencyKey("🛍".repeat(128))).value()).hasSize(64);
    }

    @Test
    @DisplayName("不正な商店識別子・鍵を拒否して値を例外に含めない")
    void rejectsInvalidMerchantAndKey() {
        // Given
        HmacPspOperationDigester digester = new HmacPspOperationDigester(syntheticKey());
        String invalidMerchant = "fixture-merchant" + Character.toString(0);
        String invalidSurrogate = "fixture-merchant" + Character.toString(Character.MIN_SURROGATE);
        // When・Then
        Assertions.assertThatThrownBy(() -> digester.keyHash(invalidMerchant, PspOperationType.VOID, IDEMPOTENCY_KEY))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid PSP operation digest input");
        Assertions.assertThatThrownBy(() -> digester.voidInputHash(invalidSurrogate, AUTHORIZATION_ID))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid PSP operation digest input");
        Assertions.assertThatThrownBy(() -> digester.voidInputHash("🛍".repeat(129), AUTHORIZATION_ID))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid PSP merchant identifier");
        Assertions.assertThatThrownBy(() -> digester.voidInputHash(" ", AUTHORIZATION_ID))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid PSP merchant identifier");
        Assertions.assertThatThrownBy(() -> digester.keyHash(MERCHANT_ID, null, IDEMPOTENCY_KEY))
                .isInstanceOf(NullPointerException.class).hasMessage("PSP operation is required");
        Assertions.assertThatThrownBy(() -> digester.keyHash(MERCHANT_ID, PspOperationType.VOID, null))
                .isInstanceOf(NullPointerException.class).hasMessage("Idempotency key is required");
        Assertions.assertThatThrownBy(() -> digester.voidInputHash(MERCHANT_ID, null))
                .isInstanceOf(NullPointerException.class).hasMessage("Authorization ID is required");
        Assertions.assertThatThrownBy(() -> new HmacPspOperationDigester(null))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid PSP operation digest key");
        Assertions.assertThatThrownBy(() -> new HmacPspOperationDigester(new byte[31]))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid PSP operation digest key");
        Assertions.assertThatThrownBy(() -> new HmacPspOperationDigester(new byte[33]))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid PSP operation digest key");
    }

    @Test
    @DisplayName("生成後の配列変更が鍵を変更せずダイジェスターの文字列表現も秘匿する")
    void keepsKeyImmutableAndRedacted() {
        // Given
        byte[] secret = syntheticKey();
        HmacPspOperationDigester digester = new HmacPspOperationDigester(secret);
        // When
        Arrays.fill(secret, (byte) 0);
        OperationDigest hash = digester.keyHash(MERCHANT_ID, PspOperationType.VOID, IDEMPOTENCY_KEY);
        // Then
        Assertions.assertThat(hash.value()).isEqualTo("883a93600f8fe6b014491e157ac196962c75fbbbeee531ce2a1ca8251673269d");
        Assertions.assertThat(digester.toString()).isEqualTo("HmacPspOperationDigester[redacted]");
    }

    @Test
    @DisplayName("売上確定の符号化とHMACは承認済みv1ベクトルに一致する")
    void matchesCaptureInputVector() {
        // Given
        HmacPspOperationDigester digester = new HmacPspOperationDigester(syntheticKey());
        Money amount = new Money(1000, Money.Currency.JPY);
        // When
        byte[] encoded = HmacPspOperationDigester.encodeCaptureInput(MERCHANT_ID, AUTHORIZATION_ID, amount);
        OperationDigest digest = digester.captureInputHash(MERCHANT_ID, AUTHORIZATION_ID, amount);
        // Then
        Assertions.assertThat(HexFormat.of().formatHex(encoded)).isEqualTo(
                "000000107073702d6f7065726174696f6e2f763100000005494e50555400000010666978747572652d6d65726368616e740000000743415054555245018f000000007000800000000000000100000000000003e84a5059");
        Assertions.assertThat(digest.value()).isEqualTo("6691aa3a65eb6bfb45898d110ffabac52e28587f72ea2d8b500aa4b557f89140");
        Assertions.assertThat(digester.captureInputHash(MERCHANT_ID, AUTHORIZATION_ID, new Money(1001, Money.Currency.JPY)))
                .isNotEqualTo(digest);
        Assertions.assertThat(digester.captureInputHash("other-merchant", AUTHORIZATION_ID, amount)).isNotEqualTo(digest);
        Assertions.assertThat(digester.captureInputHash(MERCHANT_ID,
                new AuthorizationId(UUID.fromString("018f0000-0000-7000-8000-000000000002")), amount)).isNotEqualTo(digest);
        Assertions.assertThat(digester.voidInputHash(MERCHANT_ID, AUTHORIZATION_ID)).isNotEqualTo(digest);
    }

    @Test
    @DisplayName("与信要求は顧客・手段・試行・金額・元確認tokenを固定順に符号化する")
    void matchesAuthorizeInputVector() {
        // Given
        HmacPspOperationDigester digester = new HmacPspOperationDigester(syntheticKey());
        PaymentCustomerId customer = new PaymentCustomerId(UUID.fromString("018f0000-0000-7000-8000-000000000002"));
        PaymentMethodId method = new PaymentMethodId(UUID.fromString("018f0000-0000-7000-8000-000000000003"));
        MerchantAttemptId attempt = new MerchantAttemptId(UUID.fromString("018f0000-0000-7000-8000-000000000004"));
        Money amount = new Money(1000, Money.Currency.JPY);
        MockVerificationToken token = new MockVerificationToken("fixture-verification");
        // When
        byte[] encoded = HmacPspOperationDigester.encodeAuthorizeInput(MERCHANT_ID, customer, method, attempt, amount, token);
        OperationDigest digest = digester.authorizeInputHash(MERCHANT_ID, customer, method, attempt, amount, token);
        // Then
        Assertions.assertThat(HexFormat.of().formatHex(encoded)).isEqualTo(
                "000000107073702d6f7065726174696f6e2f763100000005494e50555400000010666978747572652d6d65726368616e7400000009415554484f52495a45018f0000000070008000000000000002018f0000000070008000000000000003018f000000007000800000000000000400000000000003e84a505900000014666978747572652d766572696669636174696f6e");
        Assertions.assertThat(digest.value()).isEqualTo("8e61ad7ea00060b92601291c4c482a2752d9ec27fd79887875a4b619ca075ab0");
        Assertions.assertThat(digester.authorizeInputHash(MERCHANT_ID, customer, method, attempt, amount,
                new MockVerificationToken("fixture-verification-other"))).isNotEqualTo(digest);
        Assertions.assertThat(digester.authorizeInputHash(MERCHANT_ID, customer, method, attempt,
                new Money(1001, Money.Currency.JPY), token)).isNotEqualTo(digest);
    }

    @Test
    @DisplayName("返金の符号化とHMACは承認済みv1固定ベクトルに一致する")
    void matchesRefundVector() {
        // Given
        HmacPspOperationDigester digester = new HmacPspOperationDigester(syntheticKey());
        CaptureId capture = new CaptureId(UUID.fromString("018f0000-0000-7000-8000-000000000005"));
        MerchantRefundReference reference = new MerchantRefundReference(UUID.fromString("018f0000-0000-7000-8000-000000000006"));
        Money amount = new Money(300, Money.Currency.JPY);
        // When
        byte[] keyBytes = HmacPspOperationDigester.encodeKey(MERCHANT_ID, PspOperationType.REFUND, IDEMPOTENCY_KEY);
        byte[] inputBytes = HmacPspOperationDigester.encodeRefundInput(MERCHANT_ID, capture, reference, amount);
        OperationDigest keyHash = digester.keyHash(MERCHANT_ID, PspOperationType.REFUND, IDEMPOTENCY_KEY);
        OperationDigest inputHash = digester.refundInputHash(MERCHANT_ID, capture, reference, amount);
        // Then
        Assertions.assertThat(HexFormat.of().formatHex(keyBytes)).isEqualTo(
                "000000107073702d6f7065726174696f6e2f7631000000034b455900000010666978747572652d6d65726368616e7400000006524546554e4400000012666978747572652d6b65792d313233343536");
        Assertions.assertThat(HexFormat.of().formatHex(inputBytes)).isEqualTo(
                "000000107073702d6f7065726174696f6e2f763100000005494e50555400000010666978747572652d6d65726368616e7400000006524546554e44018f0000000070008000000000000005018f0000000070008000000000000006000000000000012c4a5059");
        Assertions.assertThat(keyHash.value()).isEqualTo("ccf6b25bd2f948c6c0d20a45721481e04bd660534086a60ebeb899443c209f1d");
        Assertions.assertThat(inputHash.value()).isEqualTo("c90510e1bd278ab55e936a666749ff3e7ec37e5ed132db93b0f82d108e094a6d");
        Assertions.assertThat(digester.refundInputHash(MERCHANT_ID, capture, reference, new Money(301, Money.Currency.JPY)))
                .isNotEqualTo(inputHash);
    }

    private static byte[] syntheticKey() {
        return HexFormat.of().parseHex("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f");
    }
}
