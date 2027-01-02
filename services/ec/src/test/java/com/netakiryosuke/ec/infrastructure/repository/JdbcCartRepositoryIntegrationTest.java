package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.Cart;
import com.netakiryosuke.ec.domain.entity.CartItem;
import com.netakiryosuke.ec.domain.valueobject.CartState;
import com.netakiryosuke.ec.test.support.GuardedCartFixtureDataSource;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "EC_CART_JDBC_TEST_ISOLATED", matches = "true")
class JdbcCartRepositoryIntegrationTest {
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2027-01-01T00:00:00.123456Z");
    private final GuardedCartFixtureDataSource dataSource = GuardedCartFixtureDataSource.create(
            System.getenv("EC_CART_JDBC_TEST_URL"), System.getenv("EC_CART_JDBC_TEST_USER"),
            System.getenv("EC_CART_JDBC_TEST_PASSWORD"), System.getenv("EC_CART_JDBC_TEST_MARKER"));
    private final JdbcClient jdbcClient = JdbcClient.create(dataSource);
    private final JdbcCartRepository repository = new JdbcCartRepository(jdbcClient);
    private final TransactionTemplate transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));

    @Test
    @DisplayName("所有カートを作成し親ロック下の明細追加・加算・変更・削除と古い版の拒否を確認する")
    void persistsOwnedCartItemTransitions() {
        // Given
        UUID cartId = UUID.fromString("018f0000-0000-7000-8000-000000000007");
        UUID memberId = UUID.randomUUID();
        UUID skuId = UUID.randomUUID();
        Cart initial = Cart.owned(cartId, memberId);

        // When・Then
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            repository.save(initial);
            Cart locked = repository.findByIdForUpdate(cartId).orElseThrow();
            Assertions.assertThat(locked).isEqualTo(initial);

            Cart added = locked.addItem(skuId, 2, locked.version());
            Assertions.assertThat(repository.save(added)).isEqualTo(added);
            Cart incremented = added.addItem(skuId, 3, added.version());
            Assertions.assertThat(repository.save(incremented)).isEqualTo(incremented);
            Assertions.assertThatThrownBy(() -> repository.save(added)).isInstanceOf(OptimisticLockingFailureException.class);
            Assertions.assertThat(repository.findById(cartId)).contains(incremented);

            Cart updated = incremented.updateItem(skuId, 7, incremented.version());
            Assertions.assertThat(repository.save(updated)).isEqualTo(updated);
            Assertions.assertThat(repository.findById(cartId)).contains(updated);
            Cart removed = updated.removeItem(skuId, updated.version());
            Assertions.assertThat(repository.save(removed)).isEqualTo(removed);
            Assertions.assertThat(repository.findById(cartId)).contains(removed);
        });
        Assertions.assertThat(repository.findById(cartId)).isEmpty();
    }

    @Test
    @DisplayName("匿名のNULL所有者を照合し別所有者の版付き変更を拒否する")
    void updatesAnonymousItemsAndRejectsWrongOwner() {
        // Given
        UUID cartId = UUID.fromString("018f0000-0000-7000-8000-000000000010");
        UUID skuId = UUID.randomUUID();
        Cart anonymous = Cart.anonymous(cartId);
        Cart wrongOwner = Cart.owned(cartId, UUID.randomUUID());

        // When・Then
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            int inserted = jdbcClient.sql("""
                            INSERT INTO ec.carts (id, capability_hash, capability_key_version, version, created_at, updated_at, state)
                            VALUES (:cartId, :digest, 'fixture', 0, :now, :now, 'ACTIVE')
                            """)
                    .param("cartId", cartId)
                    .param("digest", "b".repeat(64))
                    .param("now", NOW)
                    .update();
            Assertions.assertThat(inserted).isEqualTo(1);
            Assertions.assertThat(repository.findByIdForUpdate(cartId)).contains(anonymous);
            Assertions.assertThatThrownBy(() -> repository.save(wrongOwner.addItem(skuId, 2, 0)))
                    .isInstanceOf(OptimisticLockingFailureException.class);
            Cart changed = anonymous.addItem(skuId, 3, 0);
            Assertions.assertThat(repository.save(changed)).isEqualTo(changed);
            Assertions.assertThat(repository.findById(cartId)).contains(changed);
        });
    }

    @Test
    @DisplayName("別TXの親ロックを競合更新が越えられず確定後も旧版の更新を拒否する")
    void serializesConcurrentCartUpdates() {
        // Given
        UUID cartId = UUID.fromString("018f0000-0000-7000-8000-000000000011");
        UUID skuId = UUID.randomUUID();
        Cart initial = Cart.owned(cartId, UUID.randomUUID());
        Cart changed = initial.addItem(skuId, 3, 0);
        Cart competitor = initial.addItem(skuId, 5, 0);
        transaction.executeWithoutResult(status -> repository.save(initial));

        // When・Then
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            transaction.executeWithoutResult(status -> {
                Assertions.assertThat(repository.findByIdForUpdate(cartId)).contains(initial);
                Assertions.assertThat(repository.save(changed)).isEqualTo(changed);
                Future<?> competing = executor.submit(() -> transaction.executeWithoutResult(other -> {
                    int configured = jdbcClient.sql("SET LOCAL lock_timeout = '500ms'").update();
                    Assertions.assertThat(configured).isZero();
                    repository.save(competitor);
                }));
                Assertions.assertThatThrownBy(() -> competing.get(5, TimeUnit.SECONDS))
                        .hasCauseInstanceOf(UncategorizedSQLException.class)
                        .satisfies(error -> Assertions.assertThat(((UncategorizedSQLException) error.getCause())
                                .getSQLException().getSQLState()).isEqualTo("55P03"));
            });
            Assertions.assertThatThrownBy(() -> transaction.execute(status -> repository.save(competitor)))
                    .isInstanceOf(OptimisticLockingFailureException.class);
            Assertions.assertThat(repository.findById(cartId)).contains(changed);
        } finally {
            transaction.executeWithoutResult(status -> {
                int removedItems = jdbcClient.sql("DELETE FROM ec.cart_items WHERE cart_id = :cartId")
                        .param("cartId", cartId).update();
                int removedCart = jdbcClient.sql("DELETE FROM ec.carts WHERE id = :cartId")
                        .param("cartId", cartId).update();
                Assertions.assertThat(removedItems).isBetween(0, 1);
                Assertions.assertThat(removedCart).isEqualTo(1);
            });
        }
    }

    @Test
    @DisplayName("一つの実DB照会で親と明細の数量・版を落とさず復元する")
    void restoresCartSnapshot() {
        // Given
        UUID cartId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        UUID first = UUID.fromString("018f0000-0000-7000-8000-000000000001");
        UUID second = UUID.fromString("018f0000-0000-7000-8000-000000000002");
        Cart expected = new Cart(cartId, memberId, CartState.CLAIMED, 4,
                List.of(new CartItem(first, 2, 1), new CartItem(second, 9007199254740991L, 4)));

        // When
        Optional<Cart> result = transaction.execute(status -> {
            // 試験行の作成と照会を同一TXに閉じ、試験結果に関わらずロールバックする。
            status.setRollbackOnly();
            Assertions.assertThat(jdbcClient.sql("""
                    INSERT INTO ec.carts (id, owner_member_id, version, created_at, updated_at, state)
                    VALUES (:id, :memberId, :version, :now, :now, 'CLAIMED')
                    """).param("id", cartId).param("memberId", memberId).param("version", expected.version())
                    .param("now", NOW).update()).isEqualTo(1);
            for (CartItem item : expected.items().reversed()) {
                Assertions.assertThat(jdbcClient.sql("""
                        INSERT INTO ec.cart_items (cart_id, sku_id, quantity, line_version)
                        VALUES (:cartId, :skuId, :quantity, :lineVersion)
                        """).param("cartId", cartId).param("skuId", item.skuId())
                        .param("quantity", item.quantity()).param("lineVersion", item.lineVersion()).update()).isEqualTo(1);
            }

            return repository.findById(cartId);
        });

        // Then
        Assertions.assertThat(result).contains(expected);
    }

    @Test
    @DisplayName("所有証明を持つ匿名カートの明細なし状態を復元し証明そのものを返さない")
    void restoresAnonymousEmptyCart() {
        // Given
        UUID cartId = UUID.randomUUID();
        Cart expected = new Cart(cartId, null, CartState.ACTIVE, 0, List.of());

        // When
        List<Optional<Cart>> results = transaction.execute(status -> {
            status.setRollbackOnly();
            Assertions.assertThat(jdbcClient.sql("""
                    INSERT INTO ec.carts (id, capability_hash, capability_key_version, version, created_at, updated_at, state)
                    VALUES (:id, :digest, :keyVersion, 0, :now, :now, 'ACTIVE')
                    """).param("id", cartId).param("digest", "a".repeat(64)).param("keyVersion", "fixture")
                    .param("now", NOW).update()).isEqualTo(1);

            return List.of(repository.findById(cartId), repository.findById(UUID.randomUUID()));
        });

        // Then
        Assertions.assertThat(results).containsExactly(Optional.of(expected), Optional.empty());
    }
}
