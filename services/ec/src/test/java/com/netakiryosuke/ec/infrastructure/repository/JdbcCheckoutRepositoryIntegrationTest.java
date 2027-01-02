package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.Cart;
import com.netakiryosuke.ec.domain.entity.Checkout;
import com.netakiryosuke.ec.domain.entity.CheckoutLine;
import com.netakiryosuke.ec.domain.valueobject.CheckoutAmounts;
import com.netakiryosuke.ec.domain.valueobject.CheckoutSelection;
import com.netakiryosuke.ec.domain.valueobject.DeliveryDestination;
import com.netakiryosuke.ec.domain.valueobject.PriceType;
import com.netakiryosuke.ec.test.support.GuardedCartFixtureDataSource;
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

@EnabledIfEnvironmentVariable(named = "EC_CART_JDBC_TEST_ISOLATED", matches = "true")
class JdbcCheckoutRepositoryIntegrationTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00.123456Z");
    private final GuardedCartFixtureDataSource dataSource = GuardedCartFixtureDataSource.create(
            System.getenv("EC_CART_JDBC_TEST_URL"), System.getenv("EC_CART_JDBC_TEST_USER"),
            System.getenv("EC_CART_JDBC_TEST_PASSWORD"), System.getenv("EC_CART_JDBC_TEST_MARKER"));
    private final JdbcClient jdbcClient = JdbcClient.create(dataSource);
    private final JdbcCheckoutRepository repository = new JdbcCheckoutRepository(jdbcClient);
    private final TransactionTemplate transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));

    @Test
    @DisplayName("見積未確定の選択明細と確定見積を復元し、失効・取消時に配送先を消去する")
    void restoresSelectionQuoteAndMasksDestination() {
        // Given
        Checkout requested = newCheckout();
        CheckoutLine line = quotedLine(requested);
        CheckoutAmounts amounts = new CheckoutAmounts(100, 0, 10, 110, 10, 100, 1);
        Checkout opened = requested.open(0, UUID.randomUUID(), NOW.plusSeconds(900), NOW,
                UUID.randomUUID(), 1, amounts, List.of(line));
        DeliveryDestination destination = new DeliveryDestination("宛名", "1234567", "東京都",
                "千代田区", "1-1", null, "09000000000");
        Checkout updated = opened.update(1, NOW, destination, 0, opened.quoteId(), 2, amounts, List.of(line));

        // When
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            seedCart(requested);
            repository.save(requested);
            Assertions.assertThat(repository.findByIdForUpdate(requested.id())).contains(requested);
            Assertions.assertThat(jdbcClient.sql("SELECT gross_yen IS NULL FROM ec.checkout_lines WHERE checkout_id = :id")
                    .param("id", requested.id()).query(Boolean.class).single()).isTrue();
            repository.save(opened);
            Assertions.assertThat(repository.findById(opened.id())).contains(opened);
            repository.save(updated);
            Assertions.assertThat(repository.findById(updated.id())).contains(updated);
            int corrupted = jdbcClient.sql("""
                    UPDATE ec.checkouts SET delivery_snapshot = jsonb_set(delivery_snapshot, '{phone}', '123'::jsonb)
                    WHERE id = :id
                    """).param("id", updated.id()).update();
            Assertions.assertThat(corrupted).isEqualTo(1);
            Assertions.assertThatThrownBy(() -> repository.findById(updated.id()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Invalid checkout delivery snapshot");
            int restored = jdbcClient.sql("""
                    UPDATE ec.checkouts
                    SET delivery_snapshot = jsonb_set(delivery_snapshot, '{phone}', to_jsonb(CAST(:phone AS text)))
                    WHERE id = :id
                    """).param("id", updated.id()).param("phone", destination.phone()).update();
            Assertions.assertThat(restored).isEqualTo(1);
            Checkout cancelled = updated.cancel(updated.version());
            repository.save(cancelled);
            Assertions.assertThat(repository.findById(cancelled.id())).contains(cancelled);
            Assertions.assertThat(jdbcClient.sql("SELECT delivery_snapshot IS NULL FROM ec.checkouts WHERE id = :id")
                    .param("id", cancelled.id()).query(Boolean.class).single()).isTrue();
            Assertions.assertThatThrownBy(() -> repository.save(updated.expire(updated.version(), NOW.plusSeconds(900))))
                    .isInstanceOf(OptimisticLockingFailureException.class);
        });

        // Then
        Assertions.assertThat(repository.findById(requested.id())).isEmpty();
    }

    @Test
    @DisplayName("書込TX外の保存・行ロックは拒否する")
    void requiresTransaction() {
        // Given
        Checkout requested = newCheckout();

        // When
        Throwable saveFailure = Assertions.catchThrowable(() -> repository.save(requested));
        Throwable lockFailure = Assertions.catchThrowable(() -> repository.findByIdForUpdate(requested.id()));

        // Then
        Assertions.assertThat(saveFailure).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(lockFailure).isInstanceOf(IllegalStateException.class);
    }

    private static Checkout newCheckout() {
        UUID cartId = UUID.fromString("01944ab0-0000-7000-8000-000000000011");
        UUID checkoutId = UUID.fromString("01944ab0-0000-7000-8000-000000000012");
        UUID lineId = UUID.fromString("01944ab0-0000-7000-8000-000000000013");
        UUID skuId = UUID.randomUUID();
        Cart cart = Cart.owned(cartId, UUID.randomUUID()).addItem(skuId, 1, 0);
        return Checkout.request(checkoutId, cart, List.of(skuId), List.of(lineId), NOW);
    }

    private static CheckoutLine quotedLine(Checkout checkout) {
        CheckoutSelection selection = checkout.selections().getFirst();
        return new CheckoutLine(checkout.id(), selection.lineId(), checkout.cartId(), selection.skuId(),
                selection.quantity(), selection.cartLineVersion(), UUID.randomUUID(), "分類", "商品", 1, 100,
                PriceType.INCLUSIVE, UUID.randomUUID(), UUID.randomUUID(), "rule-v1", 1000,
                true, true, true, true, 100, 0, 100, 9, 91, 1);
    }

    private void seedCart(Checkout checkout) {
        jdbcClient.sql("""
                INSERT INTO ec.carts (id, owner_member_id, version, created_at, updated_at, state)
                VALUES (:id, :member, :version, :now, :now, 'CLAIMED')
                """)
                .param("id", checkout.cartId())
                .param("member", checkout.memberId())
                .param("version", checkout.cartVersion())
                .param("now", NOW.atOffset(ZoneOffset.UTC))
                .update();
    }
}
