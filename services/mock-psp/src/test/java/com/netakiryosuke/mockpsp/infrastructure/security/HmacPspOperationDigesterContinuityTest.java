package com.netakiryosuke.mockpsp.infrastructure.security;

import com.netakiryosuke.mockpsp.domain.valueobject.IdempotencyKey;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HmacPspOperationDigesterContinuityTest {
    private static final String ASSIGNMENT_ID = "fixture-assignment";
    private static final String KEY_VERSION = "fixture-version";
    private static final String EVIDENCE = "c739423887b731be8c05ffc4e026cbd4f353b7108a27407d6bc133e7e7f589c1";
    private static final String FAILURE = "PSP operation key continuity unavailable";

    @Test
    @DisplayName("鍵・割当・版が一致すると固定証跡の照合に成功する")
    void verifiesFixedVector() {
        // Given
        HmacPspOperationDigester digester = new HmacPspOperationDigester(syntheticKey());
        // When
        String evidence = digester.continuityEvidence(ASSIGNMENT_ID, KEY_VERSION);
        // Then
        Assertions.assertThat(evidence).isEqualTo(EVIDENCE);
        Assertions.assertThatCode(() -> digester.requireContinuity(ASSIGNMENT_ID, KEY_VERSION,
                ASSIGNMENT_ID, KEY_VERSION, EVIDENCE)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("同じ長さの別鍵と別の割当・版による証跡を拒否する")
    void rejectsDifferentKeyAssignmentAndVersion() {
        // Given
        byte[] otherSecret = syntheticKey();
        otherSecret[0] = 1;
        HmacPspOperationDigester digester = new HmacPspOperationDigester(syntheticKey());
        HmacPspOperationDigester otherKey = new HmacPspOperationDigester(otherSecret);
        // When・Then
        Assertions.assertThatThrownBy(() -> otherKey.requireContinuity(ASSIGNMENT_ID, KEY_VERSION,
                ASSIGNMENT_ID, KEY_VERSION, EVIDENCE)).isInstanceOf(IllegalStateException.class).hasMessage(FAILURE);
        Assertions.assertThatThrownBy(() -> digester.requireContinuity(ASSIGNMENT_ID, KEY_VERSION,
                "other-assignment", KEY_VERSION, EVIDENCE)).isInstanceOf(IllegalStateException.class).hasMessage(FAILURE);
        Assertions.assertThatThrownBy(() -> digester.requireContinuity(ASSIGNMENT_ID, KEY_VERSION,
                ASSIGNMENT_ID, "other-version", EVIDENCE)).isInstanceOf(IllegalStateException.class).hasMessage(FAILURE);
        Assertions.assertThatThrownBy(() -> digester.requireContinuity("other-assignment", KEY_VERSION,
                "other-assignment", KEY_VERSION, EVIDENCE)).isInstanceOf(IllegalStateException.class).hasMessage(FAILURE);
        Assertions.assertThatThrownBy(() -> digester.requireContinuity(ASSIGNMENT_ID, "other-version",
                ASSIGNMENT_ID, "other-version", EVIDENCE)).isInstanceOf(IllegalStateException.class).hasMessage(FAILURE);
    }

    @Test
    @DisplayName("証跡欠損・不正形式・空の割当・版では継続性を確認しない")
    void rejectsMissingOrMalformedEvidence() {
        // Given
        HmacPspOperationDigester digester = new HmacPspOperationDigester(syntheticKey());
        String[] invalidEvidence = {null, "", EVIDENCE.toUpperCase(Locale.ROOT), "x".repeat(64),
                EVIDENCE.substring(1), "0".repeat(64)};
        String invalidAssignment = "invalid" + Character.toString(0);
        String invalidVersion = Character.toString(Character.MIN_SURROGATE);
        // When・Then
        for (String evidence : invalidEvidence) {
            Assertions.assertThatThrownBy(() -> digester.requireContinuity(ASSIGNMENT_ID, KEY_VERSION,
                    ASSIGNMENT_ID, KEY_VERSION, evidence)).isInstanceOf(IllegalStateException.class).hasMessage(FAILURE);
        }
        Assertions.assertThatThrownBy(() -> digester.requireContinuity(ASSIGNMENT_ID, KEY_VERSION,
                null, KEY_VERSION, EVIDENCE)).isInstanceOf(IllegalStateException.class).hasMessage(FAILURE);
        Assertions.assertThatThrownBy(() -> digester.requireContinuity(null, KEY_VERSION,
                null, KEY_VERSION, EVIDENCE)).isInstanceOf(IllegalStateException.class).hasMessage(FAILURE);
        Assertions.assertThatThrownBy(() -> digester.requireContinuity(ASSIGNMENT_ID, " ",
                ASSIGNMENT_ID, " ", EVIDENCE)).isInstanceOf(IllegalStateException.class).hasMessage(FAILURE)
                .hasNoCause();
        Assertions.assertThatThrownBy(() -> digester.requireContinuity(invalidAssignment, KEY_VERSION,
                invalidAssignment, KEY_VERSION, EVIDENCE)).isInstanceOf(IllegalStateException.class)
                .hasMessage(FAILURE).hasNoCause();
        Assertions.assertThatThrownBy(() -> digester.requireContinuity(ASSIGNMENT_ID, invalidVersion,
                ASSIGNMENT_ID, invalidVersion, EVIDENCE)).isInstanceOf(IllegalStateException.class)
                .hasMessage(FAILURE).hasNoCause();
    }

    @Test
    @DisplayName("用途分離・長さ付き符号化で別の入力や既存操作を混同しない")
    void separatesEvidenceFromOperationAndOtherIdentifiers() {
        // Given
        HmacPspOperationDigester digester = new HmacPspOperationDigester(syntheticKey());
        // When・Then
        Assertions.assertThat(digester.continuityEvidence("ab", "c"))
                .isNotEqualTo(digester.continuityEvidence("a", "bc"));
        Assertions.assertThat(digester.continuityEvidence("é", KEY_VERSION))
                .isNotEqualTo(digester.continuityEvidence("e\u0301", KEY_VERSION));
        Assertions.assertThat(digester.continuityEvidence("🛍", KEY_VERSION)).hasSize(64);
        Assertions.assertThat(EVIDENCE)
                .isNotEqualTo("883a93600f8fe6b014491e157ac196962c75fbbbeee531ce2a1ca8251673269d")
                .isNotEqualTo("4b2bd359b4dab8d1e35309afbe7d347b18074c972fd2fb4e54e55e8104db5c3a");
        Assertions.assertThatThrownBy(() -> digester.continuityEvidence("invalid" + Character.toString(0), KEY_VERSION))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid PSP operation key continuity identifier");
        Assertions.assertThatThrownBy(() -> digester.continuityEvidence(ASSIGNMENT_ID, Character.toString(Character.MIN_SURROGATE)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid PSP operation key continuity identifier");
    }

    @Test
    @DisplayName("32バイト以外の鍵を拒否し、元配列変更後も鍵を保持して秘匿する")
    void rejectsInvalidLengthAndProtectsKey() {
        // Given
        byte[] secret = syntheticKey();
        HmacPspOperationDigester digester = new HmacPspOperationDigester(secret);
        // When
        Arrays.fill(secret, (byte) 0);
        // Then
        Assertions.assertThat(digester.continuityEvidence(ASSIGNMENT_ID, KEY_VERSION)).isEqualTo(EVIDENCE);
        Assertions.assertThat(digester.keyHash("fixture-merchant", PspOperationType.VOID,
                new IdempotencyKey("fixture-key-123456")).value())
                .isEqualTo("883a93600f8fe6b014491e157ac196962c75fbbbeee531ce2a1ca8251673269d");
        Assertions.assertThat(digester.toString()).isEqualTo("HmacPspOperationDigester[redacted]");
        Assertions.assertThatThrownBy(() -> new HmacPspOperationDigester(null))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid PSP operation digest key");
        Assertions.assertThatThrownBy(() -> new HmacPspOperationDigester(new byte[31]))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid PSP operation digest key");
        Assertions.assertThatThrownBy(() -> new HmacPspOperationDigester(new byte[33]))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid PSP operation digest key");
    }

    private static byte[] syntheticKey() {
        return HexFormat.of().parseHex("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f");
    }
}
