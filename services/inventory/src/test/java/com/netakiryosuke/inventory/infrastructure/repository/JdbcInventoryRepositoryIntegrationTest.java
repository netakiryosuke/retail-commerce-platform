package com.netakiryosuke.inventory.infrastructure.repository;

import com.netakiryosuke.inventory.domain.InventoryLimits;
import com.netakiryosuke.inventory.domain.entity.Inventory;
import com.netakiryosuke.inventory.domain.entity.InventoryReservation;
import com.netakiryosuke.inventory.domain.valueobject.CheckoutId;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationLine;
import com.netakiryosuke.inventory.domain.valueobject.InventoryReservationState;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "INVENTORY_JDBC_TEST_ISOLATED", matches = "true")
class JdbcInventoryRepositoryIntegrationTest {
    private static final Instant CREATED_AT = Instant.parse("2027-01-01T00:00:00.123456Z");
    private static final Instant EXPIRES_AT = CREATED_AT.plusSeconds(900);
    private final GuardedInventoryFixtureDataSource dataSource = GuardedInventoryFixtureDataSource.create(
            System.getenv("INVENTORY_JDBC_TEST_URL"), System.getenv("INVENTORY_JDBC_TEST_USER"),
            System.getenv("INVENTORY_JDBC_TEST_PASSWORD"), System.getenv("INVENTORY_JDBC_TEST_MARKER"));
    private final JdbcClient jdbcClient = JdbcClient.create(dataSource);
    private final JdbcInventoryRepository inventoryRepository = new JdbcInventoryRepository(new InventoryDao(jdbcClient), dataSource);
    private final JdbcInventoryReservationRepository reservationRepository =
            new JdbcInventoryReservationRepository(new InventoryReservationDao(jdbcClient), dataSource);
    private final TransactionTemplate transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));

    @Test
    @DisplayName("実DBから複数SKUの保存残高を全属性・時刻精度とともに未評価で復元する")
    void restoresRawBalancesFromDatabase() {
        // Given
        SkuId first = new SkuId(UUID.randomUUID());
        SkuId second = new SkuId(UUID.randomUUID());
        SkuId missing = new SkuId(UUID.randomUUID());
        Inventory firstExpected = new Inventory(first, InventoryLimits.MAX_QUANTITY, 7, CREATED_AT);
        Inventory secondExpected = new Inventory(second, 0, 0, CREATED_AT);

        // When・Then
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            insertBalance(first, InventoryLimits.MAX_QUANTITY, 7);
            insertBalance(second, 0, 0);
            Assertions.assertThat(inventoryRepository.findById(first)).contains(firstExpected);
            Assertions.assertThat(inventoryRepository.findByIds(List.of(first, second, missing, first)))
                    .containsExactlyInAnyOrder(firstExpected, secondExpected);
            Assertions.assertThat(inventoryRepository.findById(missing)).isEmpty();
            Assertions.assertThat(inventoryRepository.findByIds(List.of())).isEmpty();
            Inventory raw = inventoryRepository.findById(first).orElseThrow();
            Assertions.assertThat(raw.evaluatedAt()).isNull();
            Assertions.assertThatIllegalStateException().isThrownBy(raw::available);
        });
        Assertions.assertThat(inventoryRepository.findByIds(List.of(first, second))).isEmpty();
    }

    @Test
    @DisplayName("対象SKU群の予約を一括取得し複数SKUに一致しても重複せず全明細をDomainで評価する")
    void restoresCompleteReservationBatchFromDatabase() {
        // Given
        SkuId first = new SkuId(UUID.randomUUID());
        SkuId second = new SkuId(UUID.randomUUID());
        SkuId other = new SkuId(UUID.randomUUID());
        SkuId unrelated = new SkuId(UUID.randomUUID());
        SkuId missing = new SkuId(UUID.randomUUID());
        ReservationId heldId = new ReservationId(UUID.randomUUID());
        ReservationId expiredId = new ReservationId(UUID.randomUUID());
        ReservationId unrelatedId = new ReservationId(UUID.randomUUID());
        InventoryReservationLine firstLine = new InventoryReservationLine(first, 2);
        InventoryReservationLine secondLine = new InventoryReservationLine(second, 3);
        InventoryReservationLine otherLine = new InventoryReservationLine(other, 5);

        // When・Then
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            insertBalance(first, 10, 1);
            insertBalance(second, 10, 1);
            insertBalance(other, 10, 1);
            insertBalance(unrelated, 10, 1);
            insertReservation(heldId, InventoryReservationState.HELD);
            insertReservation(expiredId, InventoryReservationState.EXPIRED);
            insertReservation(unrelatedId, InventoryReservationState.HELD);
            insertLine(heldId, firstLine);
            insertLine(heldId, secondLine);
            insertLine(heldId, otherLine);
            insertLine(expiredId, new InventoryReservationLine(second, 4));
            insertLine(unrelatedId, new InventoryReservationLine(unrelated, 1));

            List<InventoryReservation> reservations = reservationRepository.findBySkuIds(List.of(first, second, missing));
            Assertions.assertThat(reservations).extracting(InventoryReservation::id)
                    .containsExactlyInAnyOrder(heldId, expiredId);
            InventoryReservation held = reservations.stream()
                    .filter(reservation -> reservation.id().equals(heldId)).findFirst().orElseThrow();
            Assertions.assertThat(held.lines()).containsExactlyInAnyOrder(firstLine, secondLine, otherLine);
            Assertions.assertThat(reservations).allSatisfy(item -> Assertions.assertThat(item.evaluatedAt()).isNull());
            Inventory rawFirst = inventoryRepository.findById(first).orElseThrow();
            Inventory rawSecond = inventoryRepository.findById(second).orElseThrow();
            Assertions.assertThat(rawFirst.evaluate(reservations, EXPIRES_AT.minusNanos(1000)).available()).isEqualTo(8);
            Assertions.assertThat(rawSecond.evaluate(reservations, EXPIRES_AT.minusNanos(1000)).available()).isEqualTo(7);
            Assertions.assertThat(rawFirst.evaluate(reservations, EXPIRES_AT).effectiveReserved()).isZero();
            Assertions.assertThat(rawSecond.evaluate(reservations, EXPIRES_AT).effectiveReserved()).isZero();
            Assertions.assertThat(reservationRepository.findById(heldId)).contains(held);
            Assertions.assertThat(reservationRepository.findBySkuIds(List.of(missing))).isEmpty();
            Assertions.assertThat(reservationRepository.findBySkuIds(List.of())).isEmpty();
        });
        Assertions.assertThat(reservationRepository.findBySkuIds(List.of(first, second))).isEmpty();
    }

    private void insertBalance(SkuId skuId, long onHand, long version) {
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
                    :version,
                    :updatedAt
                )
                """)
                .param("skuId", skuId.value())
                .param("onHand", onHand)
                .param("version", version)
                .param("updatedAt", CREATED_AT.atOffset(ZoneOffset.UTC))
                .update();
    }

    private void insertReservation(ReservationId reservationId, InventoryReservationState state) {
        jdbcClient.sql("""
                INSERT INTO inventory.inventory_reservations (
                    id,
                    checkout_id,
                    state,
                    created_at,
                    expires_at,
                    version
                )
                VALUES (
                    :reservationId,
                    :checkoutId,
                    :state,
                    :createdAt,
                    :expiresAt,
                    7
                )
                """)
                .param("reservationId", reservationId.value())
                .param("checkoutId", new CheckoutId(UUID.randomUUID()).value())
                .param("state", state.name())
                .param("createdAt", CREATED_AT.atOffset(ZoneOffset.UTC))
                .param("expiresAt", (state == InventoryReservationState.EXPIRED ? CREATED_AT.plusSeconds(300) : EXPIRES_AT)
                        .atOffset(ZoneOffset.UTC))
                .update();
    }

    private void insertLine(ReservationId reservationId, InventoryReservationLine line) {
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
