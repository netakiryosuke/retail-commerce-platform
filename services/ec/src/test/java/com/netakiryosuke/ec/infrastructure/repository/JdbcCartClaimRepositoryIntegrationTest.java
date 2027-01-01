package com.netakiryosuke.ec.infrastructure.repository;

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
    private final TransactionTemplate transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));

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
