package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.Product;
import com.netakiryosuke.productmaster.domain.entity.Sku;
import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "PRODUCT_MASTER_JDBC_TEST_URL", matches = "jdbc:postgresql:.*")
class JdbcSkuCostRepositoryIntegrationTest {
    private static final Instant NOW = ProductPersistenceFixture.NOW;
    private static final Instant FUTURE = Instant.parse("2027-02-01T00:00:00Z");

    private ProductPersistenceFixture fixture;
    @Test
    @DisplayName("実DBで原価期間を接続し、重複を拒否する")
    void persistsNonOverlappingCostPeriods() {
        // Given
        fixture = new ProductPersistenceFixture();

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                Sku sku = fixture.registerProduct().skus().getFirst();
                SkuCost current = cost(sku.id(), NOW, null);
                fixture.costRepository.save(current);
                fixture.costRepository.save(current.closeForSuccessor(FUTURE, NOW));
                SkuCost next = cost(sku.id(), FUTURE, null);
                fixture.costRepository.save(next);
                List<SkuCost> persisted = fixture.costRepository.findBySkuIdForUpdate(sku.id());
                Assertions.assertThat(persisted).hasSize(2);
                Assertions.assertThat(persisted.getFirst().effectiveTo()).isEqualTo(FUTURE);
                Assertions.assertThat(fixture.costRepository.findById(next.id())).contains(next);

                SkuCost overlapping = cost(sku.id(), NOW.plusSeconds(60), FUTURE.plusSeconds(60));
                Assertions.assertThatThrownBy(() -> fixture.costRepository.save(overlapping))
                        .isInstanceOf(IllegalStateException.class);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    @Test
    @DisplayName("同一SKUの原価期間を競合登録しても、先勝ちの1件だけを保存する")
    void serializesConcurrentCostWrites() throws Exception {
        // Given
        fixture = new ProductPersistenceFixture();
        Product committedProduct = fixture.transactionTemplate.execute(transaction -> fixture.registerProduct());
        UUID skuId = committedProduct.skus().getFirst().id();
        SkuCost first = cost(skuId, NOW, FUTURE);
        SkuCost second = cost(skuId, NOW.plusSeconds(60), FUTURE.plusSeconds(60));

        // When
        registerConcurrently(first, second);

        // Then
        Assertions.assertThat(fixture.costRepository.findById(first.id())).contains(first);
        Assertions.assertThat(fixture.costRepository.findById(second.id())).isEmpty();
    }


    @Test
    @DisplayName("原価期間のマイクロ秒を保存し、より細かな時刻は拒否する")
    void preservesTimestampPrecision() {
        // Given
        fixture = new ProductPersistenceFixture();
        Instant exactFrom = NOW.plusNanos(123456000);
        Instant exactTo = FUTURE.plusNanos(654321000);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                Sku sku = fixture.registerProduct().skus().getFirst();
                SkuCost exact = cost(sku.id(), exactFrom, exactTo);
                fixture.costRepository.save(exact);
                Assertions.assertThat(fixture.costRepository.findById(exact.id())).contains(exact);

                SkuCost subMicrosecond = cost(sku.id(), exactTo.plusNanos(1), null);
                Assertions.assertThatThrownBy(() -> fixture.costRepository.save(subMicrosecond))
                        .isInstanceOf(IllegalArgumentException.class);
                Assertions.assertThat(fixture.costRepository.findById(subMicrosecond.id())).isEmpty();
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    @Test
    @DisplayName("複数SKUの原価を一括取得し期間終了直前と開始境界・対象外を区別する")
    void findsEffectiveCostsAtPeriodBoundary() {
        // Given
        fixture = new ProductPersistenceFixture();

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                UUID firstSkuId = fixture.registerProduct().skus().getFirst().id();
                UUID secondSkuId = fixture.registerProduct().skus().getFirst().id();
                UUID outsideSkuId = fixture.registerProduct().skus().getFirst().id();
                SkuCost firstOldCost = cost(firstSkuId, NOW, FUTURE);
                SkuCost firstNewCost = cost(firstSkuId, FUTURE, null);
                SkuCost secondCost = cost(secondSkuId, NOW, FUTURE);
                fixture.costRepository.save(firstOldCost);
                fixture.costRepository.save(firstNewCost);
                fixture.costRepository.save(secondCost);
                fixture.costRepository.save(cost(outsideSkuId, NOW, null));

                List<UUID> requested = List.of(firstSkuId, secondSkuId);
                Assertions.assertThat(fixture.costRepository.findBySkuIdInAndEffectiveAt(requested, FUTURE.minusNanos(1)))
                        .containsExactlyInAnyOrder(firstOldCost, secondCost);
                Assertions.assertThat(fixture.costRepository.findBySkuIdInAndEffectiveAt(requested, FUTURE))
                        .containsExactly(firstNewCost);
                Assertions.assertThat(fixture.costRepository.findBySkuIdInAndEffectiveAt(requested, NOW.minusNanos(1)))
                        .isEmpty();
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    private void registerConcurrently(SkuCost first, SkuCost second) throws Exception {
        CountDownLatch inserted = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        CountDownLatch contenderStarted = new CountDownLatch(1);
        AtomicInteger winnerPid = new AtomicInteger();
        AtomicInteger contenderPid = new AtomicInteger();

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> winner = executor.submit(() -> fixture.transactionTemplate.executeWithoutResult(transaction -> {
                winnerPid.set(currentBackendPid());
                fixture.costRepository.save(first);
                inserted.countDown();
                await(allowCommit);
            }));
            try {
                await(inserted);
                Future<?> contender = executor.submit(() -> fixture.transactionTemplate.executeWithoutResult(transaction -> {
                    contenderPid.set(currentBackendPid());
                    contenderStarted.countDown();
                    Assertions.assertThatThrownBy(() -> fixture.costRepository.save(second))
                            .isInstanceOf(IllegalStateException.class);
                    transaction.setRollbackOnly();
                }));
                await(contenderStarted);
                awaitBlockedTransaction(winnerPid.get(), contenderPid.get());
                allowCommit.countDown();
                winner.get(15, TimeUnit.SECONDS);
                contender.get(15, TimeUnit.SECONDS);
            } finally {
                allowCommit.countDown();
            }
        }
    }

    private static SkuCost cost(UUID skuId, Instant effectiveFrom, Instant effectiveTo) {
        return new SkuCost(UUID.randomUUID(), skuId, 700, effectiveFrom, effectiveTo, 0, NOW);
    }

    private static void await(CountDownLatch latch) {
        try {
            Assertions.assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Test interrupted", exception);
        }
    }

    private int currentBackendPid() {
        return Objects.requireNonNull(fixture.jdbcTemplate.getJdbcTemplate().queryForObject(
                "SELECT pg_backend_pid()", Integer.class));
    }

    private void awaitBlockedTransaction(int winnerPid, int contenderPid) throws InterruptedException {
        for (int attempt = 0; attempt < 100; attempt++) {
            Boolean blocked = fixture.jdbcTemplate.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1
                        FROM pg_stat_activity AS contender
                        JOIN pg_stat_activity AS winner ON winner.pid = :winnerPid
                        WHERE contender.pid = :contenderPid
                          AND contender.application_name = :applicationName
                          AND winner.application_name = :applicationName
                          AND contender.datname = current_database() AND winner.datname = current_database()
                          AND contender.usename = current_user AND winner.usename = current_user
                          AND winner.pid = ANY(pg_blocking_pids(contender.pid))
                    )
                    """, Map.of("winnerPid", winnerPid, "contenderPid", contenderPid,
                            "applicationName", fixture.applicationName), Boolean.class);
            if (Boolean.TRUE.equals(blocked)) {
                return;
            }
            TimeUnit.MILLISECONDS.sleep(50);
        }
        Assertions.fail("Contending PostgreSQL session did not wait on the lock");
    }
}
