package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.Cart;
import com.netakiryosuke.ec.domain.entity.CartClaim;
import com.netakiryosuke.ec.test.support.GuardedCartFixtureDataSource;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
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
class JdbcCartClaimRepositoryIntegrationTest {
    private final GuardedCartFixtureDataSource dataSource = GuardedCartFixtureDataSource.create(
            System.getenv("EC_CART_JDBC_TEST_URL"), System.getenv("EC_CART_JDBC_TEST_USER"),
            System.getenv("EC_CART_JDBC_TEST_PASSWORD"), System.getenv("EC_CART_JDBC_TEST_MARKER"));
    private final JdbcClient jdbcClient = JdbcClient.create(dataSource);
    private final JdbcCartClaimRepository repository = new JdbcCartClaimRepository(jdbcClient);
    private final JdbcCartRepository cartRepository = new JdbcCartRepository(jdbcClient);
    private final TransactionTemplate transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));

    @Test
    @DisplayName("同じ書き込みTXで所有者を確定し旧能力証明を消去し引継ぎ記録を保存する")
    void persistsClaimTransition() {
        // Given
        UUID cartId = UUID.fromString("018f0000-0000-7000-8000-000000000008");
        UUID claimId = UUID.fromString("018f0000-0000-7000-8000-000000000009");
        UUID memberId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.parse("2027-01-01T00:00:00.123456Z");
        Cart anonymous = Cart.anonymous(cartId);
        Cart claimed = anonymous.claim(memberId);
        CartClaim claim = CartClaim.confirmed(claimId, claimed, now.toInstant());

        // When・Then
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            jdbcClient.sql("""
                            INSERT INTO ec.carts (id, capability_hash, capability_key_version, version, created_at, updated_at, state)
                            VALUES (:cartId, :digest, 'fixture', 0, :now, :now, 'ACTIVE')
                            """)
                    .param("cartId", cartId)
                    .param("digest", "a".repeat(64))
                    .param("now", now)
                    .update();
            Assertions.assertThat(cartRepository.findByIdForUpdate(cartId)).contains(anonymous);
            Assertions.assertThat(cartRepository.save(claimed)).isEqualTo(claimed);
            repository.save(claim);
            Assertions.assertThat(cartRepository.findById(cartId)).contains(claimed);
            Assertions.assertThat(repository.findById(claimId)).contains(claim);
            Assertions.assertThat(repository.findByCartId(cartId)).contains(claim);
            Assertions.assertThatThrownBy(() -> cartRepository.save(anonymous.claim(UUID.randomUUID())))
                    .isInstanceOf(OptimisticLockingFailureException.class);
            Assertions.assertThat(jdbcClient.sql("""
                            SELECT COUNT(*)
                            FROM ec.carts
                            WHERE id = :cartId AND capability_hash IS NULL AND capability_key_version IS NULL
                            """).param("cartId", cartId).query(Long.class).single()).isEqualTo(1L);
        });
        Assertions.assertThat(repository.findByCartId(cartId)).isEmpty();
        Assertions.assertThat(cartRepository.findById(cartId)).isEmpty();
    }

    @Test
    @DisplayName("引継ぎ記録の保存失敗で所有者・旧証明・版がすべて元に戻る")
    void rollsBackOwnershipWhenClaimInsertFails() {
        // Given
        UUID cartId = UUID.fromString("018f0000-0000-7000-8000-000000000012");
        UUID claimId = UUID.fromString("018f0000-0000-7000-8000-000000000013");
        OffsetDateTime now = OffsetDateTime.parse("2027-01-01T00:00:00.123456Z");
        Cart anonymous = Cart.anonymous(cartId);
        Cart claimed = anonymous.claim(UUID.randomUUID());
        String originalDigest = "c".repeat(64);
        transaction.executeWithoutResult(status -> {
            int inserted = jdbcClient.sql("""
                            INSERT INTO ec.carts (id, capability_hash, capability_key_version, version, created_at, updated_at, state)
                            VALUES (:cartId, :digest, 'fixture', 0, :now, :now, 'ACTIVE')
                            """)
                    .param("cartId", cartId)
                    .param("digest", originalDigest)
                    .param("now", now)
                    .update();
            Assertions.assertThat(inserted).isEqualTo(1);
        });

        // When・Then
        try {
            Assertions.assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                Assertions.assertThat(cartRepository.findByIdForUpdate(cartId)).contains(anonymous);
                Assertions.assertThat(cartRepository.save(claimed)).isEqualTo(claimed);
                repository.save(new CartClaim(claimId, cartId, UUID.randomUUID(), now.toInstant()));
            })).isInstanceOf(IllegalStateException.class).hasMessage("Confirmed cart ownership is required");
            Assertions.assertThat(cartRepository.findById(cartId)).contains(anonymous);
            Assertions.assertThat(repository.findByCartId(cartId)).isEmpty();
            Assertions.assertThat(jdbcClient.sql("""
                            SELECT COUNT(*)
                            FROM ec.carts
                            WHERE id = :cartId AND capability_hash = :digest AND capability_key_version = 'fixture'
                            """).param("cartId", cartId).param("digest", originalDigest)
                    .query(Long.class).single()).isEqualTo(1L);
        } finally {
            transaction.executeWithoutResult(status -> {
                int removed = jdbcClient.sql("DELETE FROM ec.carts WHERE id = :cartId")
                        .param("cartId", cartId).update();
                Assertions.assertThat(removed).isEqualTo(1);
            });
        }
    }

    @Test
    @DisplayName("引継ぎの確定済みID・会員・マイクロ秒時刻を実DBから復元する")
    void restoresClaim() {
        // Given
        UUID claimId = UUID.randomUUID();
        UUID cartId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.parse("2027-01-01T00:00:00.123456Z");
        CartClaim expected = new CartClaim(claimId, cartId, memberId, now.toInstant());

        // When
        List<Optional<CartClaim>> results = transaction.execute(status -> {
            status.setRollbackOnly();
            Assertions.assertThat(jdbcClient.sql("""
                    INSERT INTO ec.carts (id, owner_member_id, version, created_at, updated_at, state)
                    VALUES (:cartId, :memberId, 1, :now, :now, 'CLAIMED')
                    """).param("cartId", cartId).param("memberId", memberId).param("now", now).update()).isEqualTo(1);
            Assertions.assertThat(jdbcClient.sql("""
                    INSERT INTO ec.cart_claims (claim_id, cart_id, member_id, claimed_at)
                    VALUES (:claimId, :cartId, :memberId, :now)
                    """).param("claimId", claimId).param("cartId", cartId).param("memberId", memberId)
                    .param("now", now).update()).isEqualTo(1);

            return List.of(repository.findById(claimId), repository.findById(UUID.randomUUID()));
        });

        // Then
        Assertions.assertThat(results).containsExactly(Optional.of(expected), Optional.empty());
    }
}
