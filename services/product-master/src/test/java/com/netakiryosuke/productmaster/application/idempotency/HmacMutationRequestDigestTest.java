package com.netakiryosuke.productmaster.application.idempotency;

import com.netakiryosuke.productmaster.application.port.MutationDigestKeys;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.crypto.spec.SecretKeySpec;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class HmacMutationRequestDigestTest {
    private final MutationDigestKeys mutationDigestKeys = Mockito.mock(MutationDigestKeys.class);

    @Test
    @DisplayName("既知HMACベクトルと一致し元の入力配列の変更に影響されない")
    void matchesKnownVectorAndCopiesCanonicalInput() {
        // Given
        byte[] key = new byte[131];
        Arrays.fill(key, (byte) 0xaa);
        byte[] canonicalInput = "Test Using Larger Than Block-Size Key - Hash Key First"
                .getBytes(StandardCharsets.UTF_8);
        Mockito.when(mutationDigestKeys.keyFor("v1")).thenReturn(new SecretKeySpec(key, "HmacSHA256"));
        HmacMutationRequestDigest digest = new HmacMutationRequestDigest(mutationDigestKeys, canonicalInput);
        Arrays.fill(canonicalInput, (byte) 0);

        // When
        String result = digest.digestFor("v1");

        // Then
        Assertions.assertThat(result).isEqualTo("60e431591ee0b67f0d8a26aacbf5b77f8e0bc6213728c5140546040f0ee37f54");
        Mockito.verify(mutationDigestKeys).keyFor("v1");
        Mockito.verifyNoMoreInteractions(mutationDigestKeys);
    }

    @Test
    @DisplayName("現行鍵版と旧鍵版を混同せず同一入力でも鍵版と入力の変更を検出する")
    void usesRequestedKeyVersionOnly() {
        // Given
        byte[] oldKey = new byte[32];
        byte[] newKey = new byte[32];
        Arrays.fill(newKey, (byte) 1);
        Mockito.when(mutationDigestKeys.currentKeyVersion()).thenReturn("v2");
        Mockito.when(mutationDigestKeys.keyFor("v1")).thenReturn(new SecretKeySpec(oldKey, "HmacSHA256"));
        Mockito.when(mutationDigestKeys.keyFor("v2")).thenReturn(new SecretKeySpec(newKey, "HmacSHA256"));
        HmacMutationRequestDigest original = new HmacMutationRequestDigest(mutationDigestKeys,
                "名称".getBytes(StandardCharsets.UTF_8));
        HmacMutationRequestDigest changed = new HmacMutationRequestDigest(mutationDigestKeys,
                "名称 ".getBytes(StandardCharsets.UTF_8));

        // When
        String current = original.currentKeyVersion();
        String oldDigest = original.digestFor("v1");
        String currentDigest = original.digestFor(current);
        String changedDigest = changed.digestFor("v1");

        // Then
        Assertions.assertThat(current).isEqualTo("v2");
        Assertions.assertThat(oldDigest).isNotEqualTo(currentDigest).isNotEqualTo(changedDigest);
        Assertions.assertThat(original.toString()).doesNotContain("名称", oldDigest, currentDigest);
        Mockito.verify(mutationDigestKeys).currentKeyVersion();
        Mockito.verify(mutationDigestKeys, Mockito.times(2)).keyFor("v1");
        Mockito.verify(mutationDigestKeys).keyFor("v2");
        Mockito.verifyNoMoreInteractions(mutationDigestKeys);
    }

    @Test
    @DisplayName("旧鍵が不在又は取得障害の場合に代替鍵を照会せず機密情報を露出しない")
    void rejectsMissingOrUnavailableOldKey() {
        // Given
        HmacMutationRequestDigest digest = new HmacMutationRequestDigest(mutationDigestKeys, new byte[] {1});
        Mockito.when(mutationDigestKeys.keyFor("old")).thenReturn(null)
                .thenThrow(new IllegalStateException("private-key-provider-detail"));

        // When・Then
        for (int attempt = 0; attempt < 2; attempt++) {
            Assertions.assertThatIllegalStateException().isThrownBy(() -> digest.digestFor("old"))
                    .withMessage("Mutation digest is unavailable").withNoCause();
        }
        Mockito.verify(mutationDigestKeys, Mockito.times(2)).keyFor("old");
        Mockito.verifyNoMoreInteractions(mutationDigestKeys);
    }

    @Test
    @DisplayName("不正な鍵版・不正な現行版・未生成の正準入力を拒否する")
    void rejectsInvalidKeyVersionsAndInput() {
        // Given
        HmacMutationRequestDigest digest = new HmacMutationRequestDigest(mutationDigestKeys, new byte[] {1});
        Mockito.when(mutationDigestKeys.currentKeyVersion()).thenReturn("bad/key");

        // When・Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> digest.digestFor(null));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> digest.digestFor("bad/key"));
        Assertions.assertThatIllegalStateException().isThrownBy(digest::currentKeyVersion);
        Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new HmacMutationRequestDigest(mutationDigestKeys, new byte[0]));
        Mockito.verify(mutationDigestKeys).currentKeyVersion();
        Mockito.verifyNoMoreInteractions(mutationDigestKeys);
    }
}
