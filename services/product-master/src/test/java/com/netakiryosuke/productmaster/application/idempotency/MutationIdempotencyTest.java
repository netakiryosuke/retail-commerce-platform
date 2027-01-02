package com.netakiryosuke.productmaster.application.idempotency;

import com.netakiryosuke.productmaster.application.port.MutationRecordStore;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.IdempotencyRecord;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.MutationScope;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.Operation;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

class MutationIdempotencyTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00.123456789Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String DIGEST = "a".repeat(64);
    private final MutationScope scope = new MutationScope("b".repeat(64), Operation.CREATE_TAX_RATE, "c".repeat(64));
    private final UUID newResultId = UUID.randomUUID();
    private final UUID previousResultId = UUID.randomUUID();
    private final MutationRecordStore mutationRecordStore = Mockito.mock(MutationRecordStore.class);
    private final MutationIdempotency.RequestDigest requestDigest = Mockito.mock(MutationIdempotency.RequestDigest.class);
    private final MutationIdempotency mutationIdempotency = new MutationIdempotency(mutationRecordStore);

    @Test
    @DisplayName("新規処理権だけ取得し成功確定時刻から90日の期限を更新する")
    void claimsAndFinalizesNewMutation() {
        // Given
        IdempotencyRecord candidate = candidate("v2", DIGEST);
        Mockito.when(mutationRecordStore.lookupForUpdate(scope)).thenReturn(Optional.empty());
        Mockito.when(requestDigest.currentKeyVersion()).thenReturn("v2");
        Mockito.when(requestDigest.digestFor("v2")).thenReturn(DIGEST);
        Mockito.when(mutationRecordStore.tryInsert(candidate)).thenReturn(true);
        Clock completedClock = Clock.fixed(NOW.plusSeconds(10), ZoneOffset.UTC);

        // When
        MutationIdempotency.Claim claim = mutationIdempotency.claim(scope, newResultId, requestDigest, CLOCK);
        mutationIdempotency.finalizeSuccess(claim, completedClock);

        // Then
        Assertions.assertThat(claim.isReplay()).isFalse();
        Assertions.assertThat(claim.resultId()).isEqualTo(newResultId);
        Assertions.assertThat(claim.toString()).doesNotContain(newResultId.toString(), DIGEST);
        InOrder order = Mockito.inOrder(mutationRecordStore);
        order.verify(mutationRecordStore).lookupForUpdate(scope);
        order.verify(mutationRecordStore).tryInsert(candidate);
        order.verify(mutationRecordStore).finalizeExpiry(scope,
                completedClock.instant().truncatedTo(ChronoUnit.MICROS).plus(90, ChronoUnit.DAYS));
        order.verifyNoMoreInteractions();
    }

    @Test
    @DisplayName("再送は旧鍵版だけ照合し元の結果IDを返し期限を延長しない")
    void replaysUsingStoredKeyVersion() {
        // Given
        Mockito.when(mutationRecordStore.lookupForUpdate(scope)).thenReturn(Optional.of(previous(NOW.plusSeconds(1))));
        Mockito.when(requestDigest.digestFor("v1")).thenReturn(DIGEST);

        // When
        MutationIdempotency.Claim claim = mutationIdempotency.claim(scope, newResultId, requestDigest, CLOCK);

        // Then
        Assertions.assertThat(claim.isReplay()).isTrue();
        Assertions.assertThat(claim.resultId()).isEqualTo(previousResultId);
        Assertions.assertThatThrownBy(() -> mutationIdempotency.finalizeSuccess(claim, CLOCK))
                .isInstanceOf(IllegalStateException.class);
        Mockito.verify(requestDigest).digestFor("v1");
        Mockito.verifyNoMoreInteractions(requestDigest);
        Mockito.verify(mutationRecordStore).lookupForUpdate(scope);
        Mockito.verifyNoMoreInteractions(mutationRecordStore);
    }

    @Test
    @DisplayName("INSERT競合時は再照合して先行処理の鍵版と結果IDだけを採用する")
    void replaysAfterInsertConflict() {
        // Given
        IdempotencyRecord candidate = candidate("v2", DIGEST);
        Mockito.when(mutationRecordStore.lookupForUpdate(scope))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(previous(NOW.plusSeconds(1))));
        Mockito.when(requestDigest.currentKeyVersion()).thenReturn("v2");
        Mockito.when(requestDigest.digestFor("v2")).thenReturn(DIGEST);
        Mockito.when(requestDigest.digestFor("v1")).thenReturn(DIGEST);
        Mockito.when(mutationRecordStore.tryInsert(candidate)).thenReturn(false);

        // When
        MutationIdempotency.Claim claim = mutationIdempotency.claim(scope, newResultId, requestDigest, CLOCK);

        // Then
        Assertions.assertThat(claim.isReplay()).isTrue();
        Assertions.assertThat(claim.resultId()).isEqualTo(previousResultId);
        InOrder order = Mockito.inOrder(mutationRecordStore, requestDigest);
        order.verify(mutationRecordStore).lookupForUpdate(scope);
        order.verify(requestDigest).currentKeyVersion();
        order.verify(requestDigest).digestFor("v2");
        order.verify(mutationRecordStore).tryInsert(candidate);
        order.verify(mutationRecordStore).lookupForUpdate(scope);
        order.verify(requestDigest).digestFor("v1");
        order.verifyNoMoreInteractions();
    }

    @Test
    @DisplayName("INSERT競合後に期限削除等で行が見付からなければ再INSERTしない")
    void rejectsMissingConcurrentRecord() {
        // Given
        IdempotencyRecord candidate = candidate("v2", DIGEST);
        Mockito.when(mutationRecordStore.lookupForUpdate(scope)).thenReturn(Optional.empty());
        Mockito.when(requestDigest.currentKeyVersion()).thenReturn("v2");
        Mockito.when(requestDigest.digestFor("v2")).thenReturn(DIGEST);
        Mockito.when(mutationRecordStore.tryInsert(candidate)).thenReturn(false);

        // When・Then
        Assertions.assertThatThrownBy(() -> mutationIdempotency.claim(scope, newResultId, requestDigest, CLOCK))
                .isInstanceOf(MutationConflictException.class);
        Mockito.verify(mutationRecordStore, Mockito.times(2)).lookupForUpdate(scope);
        Mockito.verify(mutationRecordStore).tryInsert(candidate);
        Mockito.verifyNoMoreInteractions(mutationRecordStore);
    }

    @Test
    @DisplayName("同じキーの異なる入力は競合として拒否し結果を返さない")
    void rejectsChangedRequest() {
        // Given
        Mockito.when(mutationRecordStore.lookupForUpdate(scope)).thenReturn(Optional.of(previous(NOW.plusSeconds(1))));
        Mockito.when(requestDigest.digestFor("v1")).thenReturn("d".repeat(64));

        // When・Then
        Assertions.assertThatThrownBy(() -> mutationIdempotency.claim(scope, newResultId, requestDigest, CLOCK))
                .isInstanceOf(MutationConflictException.class)
                .hasMessageNotContaining(DIGEST);
        Mockito.verify(mutationRecordStore).lookupForUpdate(scope);
        Mockito.verifyNoMoreInteractions(mutationRecordStore);
        Mockito.verify(requestDigest).digestFor("v1");
        Mockito.verifyNoMoreInteractions(requestDigest);
    }

    @Test
    @DisplayName("期限一致と期限経過を拒否し鍵照合も再登録も行わない")
    void rejectsExpiredRecord() {
        // Given
        Instant boundary = NOW.truncatedTo(ChronoUnit.MICROS);
        Mockito.when(mutationRecordStore.lookupForUpdate(scope))
                .thenReturn(Optional.of(previous(boundary)))
                .thenReturn(Optional.of(previous(boundary.minusSeconds(1))));

        // When・Then
        for (int attempt = 0; attempt < 2; attempt++) {
            Assertions.assertThatThrownBy(() -> mutationIdempotency.claim(scope, newResultId, requestDigest, Clock.fixed(boundary, ZoneOffset.UTC)))
                    .isInstanceOf(MutationConflictException.class);
        }
        Mockito.verify(mutationRecordStore, Mockito.times(2)).lookupForUpdate(scope);
        Mockito.verifyNoMoreInteractions(mutationRecordStore);
        Mockito.verifyNoInteractions(requestDigest);
    }

    @Test
    @DisplayName("旧鍵を利用できなければ現在鍵で代替せず失敗閉塞する")
    void rejectsUnavailableOldKey() {
        // Given
        Mockito.when(mutationRecordStore.lookupForUpdate(scope)).thenReturn(Optional.of(previous(NOW.plusSeconds(1))));
        Mockito.when(requestDigest.digestFor("v1")).thenThrow(new IllegalStateException("Key unavailable"));

        // When・Then
        Assertions.assertThatThrownBy(() -> mutationIdempotency.claim(scope, newResultId, requestDigest, CLOCK))
                .isInstanceOf(IllegalStateException.class);
        Mockito.verify(mutationRecordStore).lookupForUpdate(scope);
        Mockito.verifyNoMoreInteractions(mutationRecordStore);
        Mockito.verify(requestDigest).digestFor("v1");
        Mockito.verifyNoMoreInteractions(requestDigest);
    }

    @Test
    @DisplayName("現行鍵版が未配備またはdigest不正ならINSERTしない")
    void rejectsUnavailableCurrentKey() {
        // Given
        Mockito.when(mutationRecordStore.lookupForUpdate(scope)).thenReturn(Optional.empty());
        Mockito.when(requestDigest.currentKeyVersion()).thenReturn(null, "v2");
        Mockito.when(requestDigest.digestFor("v2")).thenReturn("invalid");

        // When・Then
        for (int attempt = 0; attempt < 2; attempt++) {
            Assertions.assertThatThrownBy(() -> mutationIdempotency.claim(scope, newResultId, requestDigest, CLOCK))
                    .isInstanceOf(IllegalStateException.class);
        }
        Mockito.verify(mutationRecordStore, Mockito.times(2)).lookupForUpdate(scope);
        Mockito.verifyNoMoreInteractions(mutationRecordStore);
    }

    @Test
    @DisplayName("CSVの別契約を個別操作の期限・HMAC処理で置き換えない")
    void rejectsCsvOperations() {
        // Given
        MutationScope receive = new MutationScope(scope.actorScopeHash(), Operation.RECEIVE_PRODUCT_IMPORT, scope.keyHash());
        MutationScope complete = new MutationScope(scope.actorScopeHash(), Operation.IMPORT_PRODUCTS, scope.keyHash());

        // When・Then
        Assertions.assertThatThrownBy(() -> mutationIdempotency.claim(receive, newResultId, requestDigest, CLOCK))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> mutationIdempotency.claim(complete, newResultId, requestDigest, CLOCK))
                .isInstanceOf(IllegalArgumentException.class);
        Mockito.verifyNoInteractions(mutationRecordStore, requestDigest);
    }

    private IdempotencyRecord candidate(String version, String digest) {
        return new IdempotencyRecord(scope, digest, version, newResultId,
                NOW.truncatedTo(ChronoUnit.MICROS).plus(90, ChronoUnit.DAYS));
    }

    private IdempotencyRecord previous(Instant expiresAt) {
        return new IdempotencyRecord(scope, DIGEST, "v1", previousResultId, expiresAt);
    }
}
