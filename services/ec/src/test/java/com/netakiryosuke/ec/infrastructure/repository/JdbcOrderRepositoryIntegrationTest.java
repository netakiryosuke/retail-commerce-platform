package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.Order;
import com.netakiryosuke.ec.domain.entity.OrderLine;
import com.netakiryosuke.ec.domain.valueobject.OrderStatus;
import com.netakiryosuke.ec.domain.valueobject.PriceType;
import com.netakiryosuke.ec.test.support.GuardedCartFixtureDataSource;
import java.time.Instant;
import java.time.OffsetDateTime;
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

@EnabledIfEnvironmentVariable(named = "EC_CART_JDBC_TEST_ISOLATED", matches = "true")
class JdbcOrderRepositoryIntegrationTest {
    private static final Instant ACCEPTED_AT = Instant.parse("2027-01-01T00:00:00.123456Z");
    private final GuardedCartFixtureDataSource dataSource = GuardedCartFixtureDataSource.create(
            System.getenv("EC_CART_JDBC_TEST_URL"), System.getenv("EC_CART_JDBC_TEST_USER"),
            System.getenv("EC_CART_JDBC_TEST_PASSWORD"), System.getenv("EC_CART_JDBC_TEST_MARKER"));
    private final JdbcClient jdbcClient = JdbcClient.create(dataSource);
    private final JdbcOrderRepository repository = new JdbcOrderRepository(jdbcClient);
    private final TransactionTemplate transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));

    @Test
    @DisplayName("注文と固定見積明細を保存・復元し取消と出荷準備の競合で元注文を保持する")
    void savesSnapshotAndRejectsStaleTransition() {
        // Given
        Order accepted = newOrder();

        // When
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            seedDependencies(accepted);
            Assertions.assertThat(repository.save(accepted)).isEqualTo(accepted);
            Assertions.assertThat(repository.findByIdForUpdate(accepted.id())).contains(accepted);
            Order cancelling = repository.save(accepted.beginCancellation(0));

            Assertions.assertThatThrownBy(() -> repository.save(accepted.prepareShipment(0)))
                    .isInstanceOf(OptimisticLockingFailureException.class);
            Assertions.assertThat(repository.findById(accepted.id())).contains(cancelling);
            Order changedSnapshot = new Order(cancelling.id(), "changed-order-number", cancelling.checkoutId(),
                    cancelling.attemptId(), cancelling.memberId(), OrderStatus.CANCELLED, ACCEPTED_AT.plusSeconds(1),
                    cancelling.agreedGrossYen(), cancelling.agreedChargeYen(), cancelling.agreedDiscountYen(),
                    cancelling.agreedShippingYen(), cancelling.pointTotal(), cancelling.earnedRuleVersion(),
                    cancelling.pspAuthorizationId(), cancelling.inventoryReservationId(), cancelling.pointReservationId(),
                    cancelling.acceptedAt(), 2, cancelling.lines());
            Assertions.assertThatThrownBy(() -> repository.save(changedSnapshot))
                    .isInstanceOf(IllegalStateException.class);
            Assertions.assertThat(repository.findById(accepted.id())).contains(cancelling);
            Order cancelled = repository.save(cancelling.completeCancellation(1, ACCEPTED_AT.plusSeconds(1)));
            Assertions.assertThat(cancelled.state()).isEqualTo(OrderStatus.CANCELLED);
            Assertions.assertThat(cancelled.lines()).isEqualTo(accepted.lines());
        });
        // Then
        Assertions.assertThat(repository.findById(accepted.id())).isEmpty();
    }

    @Test
    @DisplayName("出荷準備が先行した注文は取消へ遷移できず注文版と明細を保持する")
    void shipmentPreparationRejectsStaleCancellation() {
        // Given
        Order accepted = newOrder();

        // When
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            seedDependencies(accepted);
            repository.save(accepted);
            Order preparing = repository.save(accepted.prepareShipment(0));

            Assertions.assertThatThrownBy(() -> repository.save(accepted.beginCancellation(0)))
                    .isInstanceOf(OptimisticLockingFailureException.class);
            Assertions.assertThat(repository.findById(accepted.id())).contains(preparing);
            Order shipping = repository.save(preparing.beginShipment(1));
            Assertions.assertThat(repository.save(shipping.confirmShipment(2)).lines()).isEqualTo(accepted.lines());
        });

        // Then
        Assertions.assertThat(repository.findById(accepted.id())).isEmpty();
    }

    @Test
    @DisplayName("更新TXの外ではロックも注文保存も拒否する")
    void requiresWriteTransaction() {
        // Given
        Order order = newOrder();

        // When
        Throwable lockFailure = Assertions.catchThrowable(() -> repository.findByIdForUpdate(order.id()));
        Throwable saveFailure = Assertions.catchThrowable(() -> repository.save(order));

        // Then
        Assertions.assertThat(lockFailure).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(saveFailure).isInstanceOf(IllegalStateException.class);
    }

    private static Order newOrder() {
        UUID orderId = UUID.fromString("018f0000-0000-7000-8000-000000000001");
        OrderLine line = new OrderLine(orderId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "分類", "商品", 1, 100, PriceType.INCLUSIVE, UUID.randomUUID(),
                1000, true, true, "rule-v1", 100, 0, 0, 100);
        return Order.accept(orderId, orderId.toString(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                100, 110, 0, 10, 0, "rule-v1", UUID.randomUUID(), UUID.randomUUID(), null,
                ACCEPTED_AT, List.of(line));
    }

    private void seedDependencies(Order order) {
        OffsetDateTime acceptedAt = OffsetDateTime.parse("2027-01-01T00:00:00.123456Z");
        UUID cartId = UUID.randomUUID();
        UUID quoteId = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO ec.carts (id, owner_member_id, version, created_at, updated_at, state)
                VALUES (:cartId, :memberId, 0, :acceptedAt, :acceptedAt, 'CLAIMED')
                """)
                .param("cartId", cartId)
                .param("memberId", order.memberId())
                .param("acceptedAt", acceptedAt)
                .update();
        jdbcClient.sql("""
                INSERT INTO ec.checkouts (id, cart_id, member_id, cart_version, state, inventory_reservation_id,
                    expires_at, requested_points, quote_id, quote_version, gross_yen, tax_yen, net_yen,
                    discount_yen, shipping_yen, charge_yen, created_at, version)
                VALUES (:checkoutId, :cartId, :memberId, 0, 'COMPLETED', :inventoryReservationId,
                    :acceptedAt, 0, :quoteId, 0, 100, 10, 100, 0, 10, 110, :acceptedAt, 0)
                """)
                .param("checkoutId", order.checkoutId())
                .param("cartId", cartId)
                .param("memberId", order.memberId())
                .param("inventoryReservationId", order.inventoryReservationId())
                .param("acceptedAt", acceptedAt)
                .param("quoteId", quoteId)
                .update();
        jdbcClient.sql("""
                INSERT INTO ec.payment_attempts (id, checkout_id, order_candidate_id, state, quote_id,
                    quote_version, charge_yen, points, payment_method_id, psp_authorization_id,
                    point_reservation_decision, external_operation_keys, version, created_at)
                VALUES (:attemptId, :checkoutId, :orderId, 'ACCEPTED', :quoteId, 0, 110, 0, :paymentMethodId,
                    :pspAuthorizationId, 'NOT_REQUIRED', CAST('{}' AS JSONB), 0, :acceptedAt)
                """)
                .param("attemptId", order.attemptId())
                .param("checkoutId", order.checkoutId())
                .param("orderId", order.id())
                .param("quoteId", quoteId)
                .param("paymentMethodId", UUID.randomUUID())
                .param("pspAuthorizationId", order.pspAuthorizationId())
                .param("acceptedAt", acceptedAt)
                .update();
    }
}
