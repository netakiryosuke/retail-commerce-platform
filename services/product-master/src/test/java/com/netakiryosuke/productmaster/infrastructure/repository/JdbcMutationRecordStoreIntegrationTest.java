package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.application.idempotency.MutationIdempotency;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.AuditAction;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.IdempotencyRecord;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.MasterAudit;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.MutationScope;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.Operation;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.ResourceType;
import com.netakiryosuke.productmaster.configuration.MutationTransactionConfiguration;
import com.netakiryosuke.productmaster.infrastructure.persistence.JdbcMutationRecordStore;
import com.netakiryosuke.productmaster.domain.entity.Brand;
import com.netakiryosuke.productmaster.domain.entity.Product;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.Mockito;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "PRODUCT_MASTER_JDBC_TEST_URL", matches = "jdbc:postgresql:.*")
class JdbcMutationRecordStoreIntegrationTest {
    private static final Instant FIRST_EXPIRY = Instant.parse("2027-04-01T00:00:00.123456Z");
    private static final Instant FINAL_EXPIRY = FIRST_EXPIRY.plusSeconds(30);

    @Test
    @DisplayName("処理権確保、競合無変更、鍵版の復元および期限の確定を同一TXで実行する")
    void persistsAndLocksRecord() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();
        MutationRecordStore mutationRecordStore = store(fixture);
        IdempotencyRecord first = record(Operation.CREATE_PRODUCT, "v1");
        IdempotencyRecord conflict = new IdempotencyRecord(first.scope(), "c".repeat(64), "v2", UUID.randomUUID(), FINAL_EXPIRY);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                Assertions.assertThat(mutationRecordStore.lookupForUpdate(first.scope())).isEmpty();
                Assertions.assertThat(mutationRecordStore.tryInsert(first)).isTrue();
                Assertions.assertThat(mutationRecordStore.tryInsert(conflict)).isFalse();
                Assertions.assertThat(mutationRecordStore.lookupForUpdate(first.scope())).contains(first);
                mutationRecordStore.finalizeExpiry(first.scope(), FINAL_EXPIRY);
                Assertions.assertThat(mutationRecordStore.lookupForUpdate(first.scope())).contains(
                        new IdempotencyRecord(first.scope(), first.requestDigest(), first.digestKeyVersion(), first.resultId(), FINAL_EXPIRY));
                Assertions.assertThatThrownBy(() -> mutationRecordStore.finalizeExpiry(record(Operation.CREATE_PRODUCT, "v1").scope(), FINAL_EXPIRY))
                        .isInstanceOf(IllegalStateException.class);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    @Test
    @DisplayName("業務・監査・冪等は共にrollbackされ、同じ監査版を二重登録できない")
    void rollsBackAllRecords() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();
        MutationRecordStore mutationRecordStore = store(fixture);
        IdempotencyRecord first = record(Operation.CREATE_PRODUCT, "v1");

        // When
        IdempotencyRecord rolledBack = fixture.transactionTemplate.execute(transaction -> {
            try {
                Product product = fixture.registerProduct();
                IdempotencyRecord actualRecord = new IdempotencyRecord(first.scope(), first.requestDigest(),
                        first.digestKeyVersion(), product.id(), first.expiresAt());
                Assertions.assertThat(mutationRecordStore.tryInsert(actualRecord)).isTrue();
                mutationRecordStore.append(audit(product.id()));
                return actualRecord;
            } finally {
                transaction.setRollbackOnly();
            }
        });

        // Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                Assertions.assertThat(fixture.productRepository.findById(rolledBack.resultId())).isEmpty();
                Assertions.assertThat(mutationRecordStore.lookupForUpdate(rolledBack.scope())).isEmpty();
                Assertions.assertThat(mutationRecordStore.tryInsert(rolledBack)).isTrue();
                MasterAudit audit = audit(rolledBack.resultId());
                mutationRecordStore.append(audit);
                MasterAudit duplicateVersion = new MasterAudit(UUID.fromString("019b6f10-3c00-7000-8000-000000000002"),
                        audit.resourceType(), audit.resourceId(), audit.version(), audit.actorRef(), audit.action(),
                        audit.reasonCode(), audit.occurredAt());
                Assertions.assertThatThrownBy(() -> mutationRecordStore.append(duplicateVersion)).isInstanceOf(DuplicateKeyException.class);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    @Test
    @DisplayName("同時に同じ処理権を確保した場合は先行1件のみが確定する")
    void serializesConcurrentInsert() throws Exception {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();
        MutationRecordStore mutationRecordStore = store(fixture);
        IdempotencyRecord first = record(Operation.UPDATE_SKU_COST, "v1");
        IdempotencyRecord second = new IdempotencyRecord(first.scope(), "d".repeat(64), "v2", UUID.randomUUID(), FINAL_EXPIRY);
        CountDownLatch start = new CountDownLatch(1);

        boolean firstWon;
        boolean secondWon;

        // When
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Boolean> firstResult = executor.submit(() -> {
                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Mutation test start timeout");
                }
                return fixture.transactionTemplate.execute(transaction -> mutationRecordStore.tryInsert(first));
            });
            Future<Boolean> secondResult = executor.submit(() -> {
                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Mutation test start timeout");
                }
                return fixture.transactionTemplate.execute(transaction -> mutationRecordStore.tryInsert(second));
            });
            start.countDown();
            firstWon = firstResult.get(25, TimeUnit.SECONDS);
            secondWon = secondResult.get(25, TimeUnit.SECONDS);
        }

        // Then
        Assertions.assertThat(firstWon).isNotEqualTo(secondWon);
        Optional<IdempotencyRecord> persisted = fixture.transactionTemplate.execute(
                transaction -> mutationRecordStore.lookupForUpdate(first.scope()));
        Assertions.assertThat(persisted).contains(firstWon ? first : second);
    }

    @Test
    @DisplayName("処理権・ブランド保存・監査・成功期限を同じTXで確定し、後続TXでは旧鍵による元IDを返す")
    void claimsAndReplaysCommittedMutation() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();
        MutationRecordStore mutationRecordStore = store(fixture);
        MutationIdempotency idempotency = new MutationIdempotency(mutationRecordStore);
        MutationScope scope = record(Operation.CREATE_BRAND, "v1").scope();
        UUID brandId = UUID.randomUUID();
        UUID auditId = new UUID(0x019b6f103c007000L, UUID.randomUUID().getLeastSignificantBits());
        Instant startedAt = Instant.parse("2027-01-01T00:00:00.123456Z");
        Clock startedClock = Clock.fixed(startedAt, ZoneOffset.UTC);
        Clock completedClock = Clock.fixed(startedAt.plusSeconds(10), ZoneOffset.UTC);
        MutationIdempotency.RequestDigest firstDigest = Mockito.mock(MutationIdempotency.RequestDigest.class);
        Mockito.when(firstDigest.currentKeyVersion()).thenReturn("v1");
        Mockito.when(firstDigest.digestFor("v1")).thenReturn("a".repeat(64));

        // When
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            MutationIdempotency.Claim claim = idempotency.claim(scope, brandId, firstDigest, startedClock);
            Assertions.assertThat(claim.isReplay()).isFalse();
            fixture.brandRepository.save(new Brand(brandId, "B-" + brandId, "試験ブランド", MasterStatus.ACTIVE, 0, startedAt));
            mutationRecordStore.append(new MasterAudit(auditId, ResourceType.BRAND, brandId, 0,
                    "test-actor", AuditAction.CREATED, "TEST", startedAt));
            idempotency.finalizeSuccess(claim, completedClock);
        });

        // Then
        MutationIdempotency.RequestDigest replayDigest = Mockito.mock(MutationIdempotency.RequestDigest.class);
        Mockito.when(replayDigest.digestFor("v1")).thenReturn("a".repeat(64));
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            MutationIdempotency.Claim replay = idempotency.claim(scope, UUID.randomUUID(), replayDigest, completedClock);
            Assertions.assertThat(replay.isReplay()).isTrue();
            Assertions.assertThat(replay.resultId()).isEqualTo(brandId);
            Assertions.assertThat(fixture.brandRepository.findById(brandId)).isPresent();
            Assertions.assertThat(mutationRecordStore.lookupForUpdate(scope)).contains(new IdempotencyRecord(
                    scope, "a".repeat(64), "v1", brandId, completedClock.instant().plus(90, ChronoUnit.DAYS)));
        });
        Mockito.verify(replayDigest).digestFor("v1");
        Mockito.verifyNoMoreInteractions(replayDigest);
    }

    @Test
    @DisplayName("CSV専用の鍵版NULLを無変換で復元し、マイクロ秒未満の保存は拒否する")
    void preservesCsvAndPrecision() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();
        MutationRecordStore mutationRecordStore = store(fixture);
        IdempotencyRecord csvRecord = record(Operation.RECEIVE_PRODUCT_IMPORT, null);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                Assertions.assertThat(mutationRecordStore.tryInsert(csvRecord)).isTrue();
                Assertions.assertThat(mutationRecordStore.lookupForUpdate(csvRecord.scope())).contains(csvRecord);
                Assertions.assertThatThrownBy(() -> mutationRecordStore.finalizeExpiry(csvRecord.scope(), FINAL_EXPIRY.plusNanos(1)))
                        .isInstanceOf(IllegalArgumentException.class);
                Assertions.assertThat(mutationRecordStore.lookupForUpdate(csvRecord.scope())).contains(csvRecord);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    @Test
    @DisplayName("実DBでも同一DataSourceの明示READ COMMITTED書込TX以外はproxyで拒否する")
    void rejectsIncompatibleTransactions() {
        // Given
        ProductPersistenceFixture fixture = new ProductPersistenceFixture();
        ProductPersistenceFixture otherFixture = new ProductPersistenceFixture();
        MutationRecordStore mutationRecordStore = store(fixture);
        MutationScope scope = record(Operation.CREATE_PRODUCT, "v1").scope();
        TransactionTemplate readOnly = new TransactionTemplate(fixture.transactionTemplate.getTransactionManager());
        readOnly.setReadOnly(true);
        readOnly.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        TransactionTemplate repeatableRead = new TransactionTemplate(fixture.transactionTemplate.getTransactionManager());
        repeatableRead.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        TransactionTemplate defaultIsolation = new TransactionTemplate(fixture.transactionTemplate.getTransactionManager());

        // When・Then
        Assertions.assertThatThrownBy(() -> mutationRecordStore.lookupForUpdate(scope))
                .isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThatThrownBy(() -> otherFixture.transactionTemplate.executeWithoutResult(transaction -> mutationRecordStore.lookupForUpdate(scope)))
                .isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThatThrownBy(() -> readOnly.executeWithoutResult(transaction -> mutationRecordStore.lookupForUpdate(scope)))
                .isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThatThrownBy(() -> repeatableRead.executeWithoutResult(transaction -> mutationRecordStore.lookupForUpdate(scope)))
                .isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThatThrownBy(() -> defaultIsolation.executeWithoutResult(transaction -> mutationRecordStore.lookupForUpdate(scope)))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private static MutationRecordStore store(ProductPersistenceFixture fixture) {
        DataSourceTransactionManager transactionManager = (DataSourceTransactionManager) fixture.transactionTemplate.getTransactionManager();
        new MutationTransactionConfiguration().validateExistingTransaction().customize(transactionManager);
        JdbcMutationRecordStore target = new JdbcMutationRecordStore(JdbcClient.create(fixture.jdbcTemplate));
        ProxyFactory proxyFactory = new ProxyFactory(target);
        proxyFactory.addAdvice(new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
        return (MutationRecordStore) proxyFactory.getProxy();
    }

    private static IdempotencyRecord record(Operation operation, String keyVersion) {
        String hash = UUID.randomUUID().toString().replace("-", "").repeat(2);
        return new IdempotencyRecord(new MutationScope(hash, operation, "b".repeat(64)),
                "a".repeat(64), keyVersion, UUID.randomUUID(), FIRST_EXPIRY);
    }

    private static MasterAudit audit(UUID resourceId) {
        return new MasterAudit(UUID.fromString("019b6f10-3c00-7000-8000-000000000001"), ResourceType.PRODUCT, resourceId,
                0, "staff-reference", AuditAction.CREATED, "FIXTURE", ProductPersistenceFixture.NOW);
    }
}
