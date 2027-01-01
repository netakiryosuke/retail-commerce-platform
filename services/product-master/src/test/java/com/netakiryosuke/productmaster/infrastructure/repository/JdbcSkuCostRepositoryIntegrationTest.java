package com.netakiryosuke.productmaster.infrastructure.repository;

import com.netakiryosuke.productmaster.domain.entity.Product;
import com.netakiryosuke.productmaster.domain.entity.Sku;
import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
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
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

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
    @DisplayName("出荷時点の半開区間を複数SKUで照会し、欠損や他SKUを補完しない")
    void looksUpEffectivePeriods() {
        // Given
        fixture = new ProductPersistenceFixture();
        Instant boundary = FUTURE.plusNanos(1000);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                UUID firstSku = fixture.registerProduct().skus().getFirst().id();
                UUID secondSku = fixture.registerProduct().skus().getFirst().id();
                UUID unrelatedSku = fixture.registerProduct().skus().getFirst().id();
                SkuCost oldCost = cost(firstSku, NOW, boundary);
                SkuCost nextCost = cost(firstSku, boundary, null);
                SkuCost secondCost = cost(secondSku, NOW, null);
                fixture.costRepository.save(oldCost);
                fixture.costRepository.save(nextCost);
                fixture.costRepository.save(secondCost);
                fixture.costRepository.save(cost(unrelatedSku, NOW, null));
                List<UUID> requested = List.of(secondSku, firstSku, UUID.randomUUID());

                Assertions.assertThat(fixture.costRepository.findBySkuIdInAndEffectiveAt(requested, NOW.minusNanos(1)))
                        .isEmpty();
                Assertions.assertThat(fixture.costRepository.findBySkuIdInAndEffectiveAt(requested, NOW))
                        .containsExactlyInAnyOrder(oldCost, secondCost);
                Assertions.assertThat(fixture.costRepository.findBySkuIdInAndEffectiveAt(requested, boundary.minusNanos(1)))
                        .containsExactlyInAnyOrder(oldCost, secondCost);
                Assertions.assertThat(fixture.costRepository.findBySkuIdInAndEffectiveAt(requested, boundary))
                        .containsExactlyInAnyOrder(nextCost, secondCost);
                Assertions.assertThat(fixture.costRepository.findBySkuIdInAndEffectiveAt(requested, boundary.plusNanos(1)))
                        .containsExactlyInAnyOrder(nextCost, secondCost);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    @Test
    @DisplayName("不整合な重複原価期間を照会しても候補を勝手に一件に絞らない")
    void preservesOverlappingCandidates() {
        // Given
        fixture = new ProductPersistenceFixture();

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                UUID skuId = fixture.registerProduct().skus().getFirst().id();
                SkuCost first = cost(skuId, NOW, FUTURE);
                SkuCost overlapping = cost(skuId, NOW.plusSeconds(1), FUTURE.plusSeconds(1));
                fixture.costRepository.save(first);
                fixture.jdbcTemplate.update("""
                        INSERT INTO product_master.sku_costs
                            (id, sku_id, unit_cost_yen, effective_from, effective_to, version, updated_at)
                        VALUES (:id, :skuId, :unitCostYen, :effectiveFrom, :effectiveTo, :version, :updatedAt)
                        """, Map.of("id", overlapping.id(), "skuId", overlapping.skuId(),
                                "unitCostYen", overlapping.unitCostYen(),
                                "effectiveFrom", OffsetDateTime.ofInstant(overlapping.effectiveFrom(), ZoneOffset.UTC),
                                "effectiveTo", OffsetDateTime.ofInstant(overlapping.effectiveTo(), ZoneOffset.UTC),
                                "version", overlapping.version(),
                                "updatedAt", OffsetDateTime.ofInstant(overlapping.updatedAt(), ZoneOffset.UTC)));
                Assertions.assertThat(fixture.costRepository.findBySkuIdInAndEffectiveAt(List.of(skuId),
                        NOW.plusSeconds(2))).containsExactlyInAnyOrder(first, overlapping);
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }

    @Test
    @DisplayName("実DBの通常原価版検索でSKU・適用時点・ページ・総件数を整合して取得する")
    void searchesCostVersionsWithConsistentTotals() {
        // Given
        fixture = new ProductPersistenceFixture();
        Instant boundary = FUTURE.plusNanos(1000);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                UUID skuId = fixture.registerProduct().skus().getFirst().id();
                UUID otherSkuId = fixture.registerProduct().skus().getFirst().id();
                SkuCost old = new SkuCost(UUID.randomUUID(), skuId, 0, NOW, boundary, 0, NOW);
                SkuCost next = new SkuCost(UUID.randomUUID(), skuId, 9007199254740991L, boundary, null, 0, NOW);
                fixture.costRepository.save(old);
                fixture.costRepository.save(next);
                fixture.costRepository.save(cost(otherSkuId, NOW, null));

                Page<SkuCost> first = fixture.costRepository.findBySkuIdAndEffectiveAt(skuId, null, PageRequest.of(0, 1));
                Page<SkuCost> second = fixture.costRepository.findBySkuIdAndEffectiveAt(skuId, null, PageRequest.of(1, 1));
                Page<SkuCost> outside = fixture.costRepository.findBySkuIdAndEffectiveAt(skuId, null, PageRequest.of(2, 1));
                Assertions.assertThat(first.getContent()).containsExactly(old);
                Assertions.assertThat(second.getContent()).containsExactly(next);
                Assertions.assertThat(first.getTotalElements()).isEqualTo(2);
                Assertions.assertThat(second.getTotalElements()).isEqualTo(2);
                Assertions.assertThat(outside.getContent()).isEmpty();
                Assertions.assertThat(outside.getTotalElements()).isEqualTo(2);
                Assertions.assertThat(fixture.costRepository.findBySkuIdAndEffectiveAt(
                        skuId, boundary.minusNanos(1), PageRequest.of(0, 10)).getContent()).containsExactly(old);
                Assertions.assertThat(fixture.costRepository.findBySkuIdAndEffectiveAt(
                        skuId, boundary, PageRequest.of(0, 10)).getContent()).containsExactly(next);
                Assertions.assertThat(fixture.costRepository.findBySkuIdAndEffectiveAt(
                        UUID.randomUUID(), null, PageRequest.of(0, 10)).getTotalElements()).isZero();
            } finally {
                transaction.setRollbackOnly();
            }
        });
    }


    @Test
    @DisplayName("SKU指定なしでは有効開始と原価版IDの順でページを取得する")
    void searchesAcrossSkusInPeriodOrder() {
        // Given
        fixture = new ProductPersistenceFixture();
        Instant early = NOW.minusSeconds(120);
        Instant tied = NOW.minusSeconds(60);

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(transaction -> {
            try {
                List<UUID> skuIds = List.of(
                        fixture.registerProduct().skus().getFirst().id(),
                        fixture.registerProduct().skus().getFirst().id(),
                        fixture.registerProduct().skus().getFirst().id())
                        .stream().sorted(Comparator.comparing(UUID::toString)).toList();
                SkuCost first = new SkuCost(UUID.randomUUID(), skuIds.getLast(), 700, early, NOW, 0, NOW);
                SkuCost second = new SkuCost(UUID.fromString("00000000-0000-4000-8000-000000000001"),
                        skuIds.get(1), 700, tied, NOW, 0, NOW);
                SkuCost third = new SkuCost(UUID.fromString("00000000-0000-4000-8000-000000000002"),
                        skuIds.getFirst(), 700, tied, NOW, 0, NOW);
                fixture.costRepository.save(third);
                fixture.costRepository.save(second);
                fixture.costRepository.save(first);

                Page<SkuCost> firstPage = fixture.costRepository.findBySkuIdAndEffectiveAt(
                        null, tied, PageRequest.of(0, 2));
                Page<SkuCost> secondPage = fixture.costRepository.findBySkuIdAndEffectiveAt(
                        null, tied, PageRequest.of(1, 2));
                Page<SkuCost> outside = fixture.costRepository.findBySkuIdAndEffectiveAt(
                        null, tied, PageRequest.of(2, 2));
                Assertions.assertThat(firstPage.getContent()).containsExactly(first, second);
                Assertions.assertThat(secondPage.getContent()).containsExactly(third);
                Assertions.assertThat(outside.getContent()).isEmpty();
                Assertions.assertThat(firstPage.getTotalElements()).isEqualTo(3);
                Assertions.assertThat(secondPage.getTotalElements()).isEqualTo(3);
                Assertions.assertThat(outside.getTotalElements()).isEqualTo(3);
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
