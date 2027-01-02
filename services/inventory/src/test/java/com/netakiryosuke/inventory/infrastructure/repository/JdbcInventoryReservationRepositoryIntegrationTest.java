package com.netakiryosuke.inventory.infrastructure.repository;

import com.netakiryosuke.inventory.domain.InventoryLimits;
import com.netakiryosuke.inventory.domain.entity.InventoryReservation;
import com.netakiryosuke.inventory.domain.valueobject.CheckoutId;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationLine;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationState;
import com.netakiryosuke.inventory.domain.valueobject.OrderId;
import com.netakiryosuke.inventory.domain.valueobject.ReleaseReason;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import com.netakiryosuke.inventory.infrastructure.dao.InventoryDao;
import com.netakiryosuke.inventory.infrastructure.dao.InventoryReservationDao;
import com.netakiryosuke.inventory.test.support.GuardedInventoryFixtureDataSource;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "INVENTORY_JDBC_TEST_ISOLATED", matches = "true")
class JdbcInventoryReservationRepositoryIntegrationTest {
    private static final Instant CREATED_AT = Instant.parse("2027-01-01T00:00:00.123456Z");
    private static final Instant EXPIRES_AT = CREATED_AT.plusSeconds(900);
    private final GuardedInventoryFixtureDataSource dataSource = GuardedInventoryFixtureDataSource.create(
            System.getenv("INVENTORY_JDBC_TEST_URL"), System.getenv("INVENTORY_JDBC_TEST_USER"),
            System.getenv("INVENTORY_JDBC_TEST_PASSWORD"), System.getenv("INVENTORY_JDBC_TEST_MARKER"));
    private final JdbcClient jdbcClient = JdbcClient.create(dataSource);
    private final JdbcInventoryReservationRepository repository =
            new JdbcInventoryReservationRepository(new InventoryReservationDao(jdbcClient), dataSource);
    private final TransactionTemplate transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));
    private final ReservationId reservationId = new ReservationId(UUID.randomUUID());
    private final CheckoutId checkoutId = new CheckoutId(UUID.randomUUID());
    private final OrderId orderId = new OrderId(UUID.randomUUID());

    @Test
    @DisplayName("実DBの予約ID・Checkout IDの照会で全明細を復元し期限境界で評価のみを変更する")
    void restoresHeldReservationWithoutWrites() {
        // Given
        InventoryReservationLine first = new InventoryReservationLine(new SkuId(UUID.randomUUID()), 1);
        InventoryReservationLine second = new InventoryReservationLine(new SkuId(UUID.randomUUID()),
                InventoryLimits.MAX_QUANTITY);

        // When・Then
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            insertReservation(InventoryReservationState.HELD, null, null);
            insertLine(first);
            insertLine(second);
            InventoryReservation rawById = repository.findById(reservationId).orElseThrow();
            InventoryReservation rawByCheckout = repository.findByCheckoutId(checkoutId).orElseThrow();
            Assertions.assertThat(rawById).isEqualTo(rawByCheckout);
            Assertions.assertThat(rawById.evaluatedAt()).isNull();
            Assertions.assertThat(rawById.state()).isEqualTo(InventoryReservationState.HELD);
            Assertions.assertThatIllegalStateException().isThrownBy(rawById::holdsStock);
            InventoryReservation before = rawById.evaluate(EXPIRES_AT.minusNanos(1000));
            InventoryReservation boundary = rawByCheckout.evaluate(EXPIRES_AT);
            Assertions.assertThat(before.id()).isEqualTo(reservationId);
            Assertions.assertThat(before.checkoutId()).isEqualTo(checkoutId);
            Assertions.assertThat(before.orderId()).isNull();
            Assertions.assertThat(before.releaseReason()).isNull();
            Assertions.assertThat(before.lines()).containsExactlyInAnyOrder(first, second);
            Assertions.assertThat(before.createdAt()).isEqualTo(CREATED_AT);
            Assertions.assertThat(before.expiresAt()).isEqualTo(EXPIRES_AT);
            Assertions.assertThat(before.evaluatedAt()).isEqualTo(EXPIRES_AT.minusNanos(1000));
            Assertions.assertThat(before.evaluatedState()).isEqualTo(InventoryReservationState.HELD);
            Assertions.assertThat(boundary.evaluatedAt()).isEqualTo(EXPIRES_AT);
            Assertions.assertThat(boundary.evaluatedState()).isEqualTo(InventoryReservationState.EXPIRED);
            Assertions.assertThat(boundary.state()).isEqualTo(InventoryReservationState.EXPIRED);
            Assertions.assertThat(rawById.state()).isEqualTo(InventoryReservationState.HELD);
            Assertions.assertThat(rawByCheckout.evaluatedAt()).isNull();
            Assertions.assertThat(boundary.version()).isEqualTo(7);
            Assertions.assertThat(boundary.lines()).containsExactlyElementsOf(before.lines());
            Assertions.assertThat(jdbcClient.sql("""
                    SELECT state
                    FROM inventory.inventory_reservations
                    WHERE id = :reservationId
                    """)
                    .param("reservationId", reservationId.value())
                    .query(String.class)
                    .single()).isEqualTo("HELD");
            Assertions.assertThat(jdbcClient.sql("""
                    SELECT version
                    FROM inventory.inventory_reservations
                    WHERE id = :reservationId
                    """)
                    .param("reservationId", reservationId.value())
                    .query(Long.class)
                    .single()).isEqualTo(7);
        });
        Assertions.assertThat(repository.findById(reservationId)).isEmpty();
        Assertions.assertThat(repository.findByCheckoutId(checkoutId)).isEmpty();
    }

    @Test
    @DisplayName("期限経過後の正式引当を固定注文IDと保存版で復元する")
    void restoresCommittedReservation() {
        // Given
        InventoryReservationLine line = new InventoryReservationLine(new SkuId(UUID.randomUUID()), 2);
        Instant evaluatedAt = EXPIRES_AT.plusSeconds(1);
        InventoryReservation expected = new InventoryReservation(reservationId, checkoutId, orderId,
                InventoryReservationState.COMMITTED, List.of(line), CREATED_AT, EXPIRES_AT, evaluatedAt, 7, null);

        // When
        InventoryReservation actual = transaction.execute(status -> {
            status.setRollbackOnly();
            insertReservation(InventoryReservationState.COMMITTED, orderId, null);
            insertLine(line);
            InventoryReservation raw = repository.findById(reservationId).orElseThrow();
            Assertions.assertThat(raw.evaluatedAt()).isNull();
            return raw.evaluate(evaluatedAt);
        });

        // Then
        Assertions.assertThat(actual).isEqualTo(expected);
        Assertions.assertThat(actual.holdsStock()).isTrue();
    }

    @Test
    @DisplayName("注文取消済みの予約を解除理由と固定注文IDを含めて復元する")
    void restoresReleasedReservation() {
        // Given
        InventoryReservationLine line = new InventoryReservationLine(new SkuId(UUID.randomUUID()), 2);
        InventoryReservation expected = new InventoryReservation(reservationId, checkoutId, orderId,
                InventoryReservationState.RELEASED, List.of(line), CREATED_AT, EXPIRES_AT, EXPIRES_AT, 7,
                ReleaseReason.ORDER_CANCELLED);

        // When
        InventoryReservation actual = transaction.execute(status -> {
            status.setRollbackOnly();
            insertReservation(InventoryReservationState.RELEASED, orderId, ReleaseReason.ORDER_CANCELLED);
            insertLine(line);
            InventoryReservation raw = repository.findByCheckoutId(checkoutId).orElseThrow();
            Assertions.assertThat(raw.evaluatedAt()).isNull();
            return raw.evaluate(EXPIRES_AT);
        });

        // Then
        Assertions.assertThat(actual).isEqualTo(expected);
        Assertions.assertThat(actual.holdsStock()).isFalse();
    }

    @Test
    @DisplayName("明細が欠損した予約は不存在や空引当として扱わず復元を拒否する")
    void rejectsReservationWithoutLines() {
        // Given
        // When・Then
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            insertReservation(InventoryReservationState.HELD, null, null);
            Assertions.assertThatIllegalStateException().isThrownBy(() ->
                    repository.findById(reservationId));
            Assertions.assertThatIllegalStateException().isThrownBy(() ->
                    repository.findByCheckoutId(checkoutId));
        });
    }

    @Test
    @DisplayName("複数SKU排他後に予約一括保存・延長・正式引当を版と不変明細を維持して実施する")
    void savesAndUpdatesReservationWithLockedSkuRows() {
        // Given
        InventoryReservationLine first = new InventoryReservationLine(
                new SkuId(UUID.fromString("018f0000-0000-7000-8000-000000000001")), 2);
        InventoryReservationLine second = new InventoryReservationLine(
                new SkuId(UUID.fromString("018f0000-0000-7000-8000-000000000002")), 3);
        JdbcInventoryRepository inventoryRepository = new JdbcInventoryRepository(new InventoryDao(jdbcClient), dataSource);

        // When・Then
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            insertBalance(first);
            insertBalance(second);
            Assertions.assertThat(inventoryRepository.findByIdsForUpdate(List.of(second.skuId(), first.skuId())))
                    .hasSize(2);
            InventoryReservation held = new InventoryReservation(reservationId, checkoutId, null,
                    InventoryReservationState.HELD, List.of(second, first), CREATED_AT, EXPIRES_AT, CREATED_AT, 0, null);
            InventoryReservation saved = repository.save(held);
            Assertions.assertThat(saved.lines()).containsExactly(second, first);
            InventoryReservation initial = repository.findByIdForUpdate(reservationId).orElseThrow();
            Assertions.assertThat(initial.lines()).containsExactly(first, second);
            Assertions.assertThat(initial.evaluatedAt()).isNull();
            InventoryReservation extended = saved.evaluate(EXPIRES_AT.minusSeconds(60)).extend();
            InventoryReservation withAlteredLine = new InventoryReservation(
                    extended.id(), extended.checkoutId(), extended.orderId(), extended.state(),
                    List.of(second, new InventoryReservationLine(first.skuId(), 1)),
                    extended.createdAt(), extended.expiresAt(), extended.evaluatedAt(), extended.version(), null);
            Assertions.assertThatIllegalArgumentException().isThrownBy(() -> repository.save(withAlteredLine));
            Assertions.assertThat(repository.save(extended).lines()).containsExactly(second, first);
            Assertions.assertThat(repository.findByIdForUpdate(reservationId).orElseThrow().expiresAt())
                    .isEqualTo(EXPIRES_AT.plusSeconds(240));
            InventoryReservation committed = extended.commit(orderId);
            repository.save(committed);
            InventoryReservation restored = repository.findByCheckoutId(checkoutId).orElseThrow();
            Assertions.assertThat(restored.orderId()).isEqualTo(orderId);
            Assertions.assertThat(restored.state()).isEqualTo(InventoryReservationState.COMMITTED);
            Assertions.assertThat(restored.version()).isEqualTo(2);
            Assertions.assertThat(restored.lines()).containsExactlyInAnyOrder(first, second);
            Assertions.assertThatIllegalStateException().isThrownBy(restored::holdsStock);
            Assertions.assertThatThrownBy(() -> repository.save(extended))
                    .isInstanceOf(OptimisticLockingFailureException.class);
        });
        Assertions.assertThat(repository.findById(reservationId)).isEmpty();
    }

    @Test
    @DisplayName("トランザクションなしの予約排他取得は拒否する")
    void rejectsUnscopedWriteLock() {
        // Given
        // When・Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> repository.findByIdForUpdate(reservationId));
    }

    private void insertReservation(InventoryReservationState state, OrderId storedOrderId, ReleaseReason releaseReason) {
        jdbcClient.sql("""
                INSERT INTO inventory.inventory_reservations (
                    id,
                    checkout_id,
                    order_id,
                    state,
                    created_at,
                    expires_at,
                    version,
                    release_reason
                )
                VALUES (
                    :reservationId,
                    :checkoutId,
                    :orderId,
                    :state,
                    :createdAt,
                    :expiresAt,
                    7,
                    :releaseReason
                )
                """)
                .param("reservationId", reservationId.value())
                .param("checkoutId", checkoutId.value())
                .param("orderId", storedOrderId == null ? null : storedOrderId.value())
                .param("state", state.name())
                .param("createdAt", CREATED_AT.atOffset(ZoneOffset.UTC))
                .param("expiresAt", EXPIRES_AT.atOffset(ZoneOffset.UTC))
                .param("releaseReason", releaseReason == null ? null : releaseReason.name())
                .update();
    }

    private void insertBalance(InventoryReservationLine line) {
        jdbcClient.sql("""
                INSERT INTO inventory.inventory_balances (
                    sku_id,
                    on_hand,
                    version,
                    updated_at
                )
                VALUES (
                    :skuId,
                    :onHand,
                    0,
                    :updatedAt
                )
                """)
                .param("skuId", line.skuId().value())
                .param("onHand", line.quantity())
                .param("updatedAt", CREATED_AT.atOffset(ZoneOffset.UTC))
                .update();
    }

    private void insertLine(InventoryReservationLine line) {
        insertBalance(line);
        jdbcClient.sql("""
                INSERT INTO inventory.inventory_reservation_lines (
                    reservation_id,
                    sku_id,
                    quantity
                )
                VALUES (
                    :reservationId,
                    :skuId,
                    :quantity
                )
                """)
                .param("reservationId", reservationId.value())
                .param("skuId", line.skuId().value())
                .param("quantity", line.quantity())
                .update();
    }
}
