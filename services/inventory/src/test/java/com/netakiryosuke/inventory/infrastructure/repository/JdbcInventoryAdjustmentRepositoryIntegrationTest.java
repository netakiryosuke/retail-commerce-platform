package com.netakiryosuke.inventory.infrastructure.repository;

import com.netakiryosuke.inventory.domain.InventoryLimits;
import com.netakiryosuke.inventory.domain.entity.InventoryAdjustment;
import com.netakiryosuke.inventory.domain.valueobject.AdjustmentId;
import com.netakiryosuke.inventory.domain.valueobject.InventoryAdjustmentKind;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import com.netakiryosuke.inventory.test.support.GuardedInventoryFixtureDataSource;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "INVENTORY_JDBC_TEST_ISOLATED", matches = "true")
class JdbcInventoryAdjustmentRepositoryIntegrationTest {
    private final GuardedInventoryFixtureDataSource dataSource = GuardedInventoryFixtureDataSource.create(
            System.getenv("INVENTORY_JDBC_TEST_URL"), System.getenv("INVENTORY_JDBC_TEST_USER"),
            System.getenv("INVENTORY_JDBC_TEST_PASSWORD"), System.getenv("INVENTORY_JDBC_TEST_MARKER"));
    private final JdbcClient jdbcClient = JdbcClient.create(dataSource);
    private final JdbcInventoryAdjustmentRepository repository = new JdbcInventoryAdjustmentRepository(jdbcClient);
    private final TransactionTemplate transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));

    @Test
    @DisplayName("実DBの調整履歴を全Domain属性とマイクロ秒精度を保って復元する")
    void restoresStoredAdjustment() {
        // Given
        AdjustmentId adjustmentId = new AdjustmentId(UUID.randomUUID());
        SkuId skuId = new SkuId(UUID.randomUUID());
        Instant occurredAt = Instant.parse("2027-01-01T00:00:00.123456Z");
        InventoryAdjustment expected = new InventoryAdjustment(adjustmentId, skuId,
                -InventoryLimits.MAX_QUANTITY, 0, InventoryAdjustmentKind.CORRECTION,
                "𠮷".repeat(128), " ".repeat(128), occurredAt);

        // When
        Optional<InventoryAdjustment> restored = transaction.execute(status -> {
            status.setRollbackOnly();
            Assertions.assertThat(jdbcClient.sql("""
                    INSERT INTO inventory.inventory_balances (sku_id, on_hand, version, updated_at)
                    VALUES (:skuId, 0, 1, :occurredAt)
                    """).param("skuId", skuId.value())
                    .param("occurredAt", OffsetDateTime.ofInstant(occurredAt, ZoneOffset.UTC)).update()).isEqualTo(1);
            Assertions.assertThat(jdbcClient.sql("""
                    INSERT INTO inventory.inventory_adjustments
                        (id, sku_id, delta, resulting_on_hand, kind, reason_code, actor_ref, occurred_at)
                    VALUES (:adjustmentId, :skuId, :delta, :resultingOnHand, :kind, :reasonCode, :actorRef, :occurredAt)
                    """).param("adjustmentId", adjustmentId.value()).param("skuId", skuId.value())
                    .param("delta", expected.delta()).param("resultingOnHand", expected.resultingOnHand())
                    .param("kind", expected.kind().name()).param("reasonCode", expected.reasonCode())
                    .param("actorRef", expected.actorRef())
                    .param("occurredAt", OffsetDateTime.ofInstant(occurredAt, ZoneOffset.UTC)).update()).isEqualTo(1);

            return repository.findById(adjustmentId);
        });

        // Then
        Assertions.assertThat(restored).contains(expected);
    }

    @Test
    @DisplayName("不明な調整IDには架空の履歴を生成せず空を返す")
    void missingAdjustmentIsEmpty() {
        // Given
        AdjustmentId missing = new AdjustmentId(UUID.randomUUID());

        // When・Then
        Assertions.assertThat(repository.findById(missing)).isEmpty();
    }
}
