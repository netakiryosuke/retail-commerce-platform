package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.CartClaim;
import com.netakiryosuke.ec.domain.repository.CartClaimRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class JdbcCartClaimRepository implements CartClaimRepository {
    private final JdbcClient jdbcClient;

    public JdbcCartClaimRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public Optional<CartClaim> findById(UUID cartClaimId) {
        return jdbcClient
                .sql("""
                        SELECT
                            claim_id,
                            cart_id,
                            member_id,
                            claimed_at
                        FROM ec.cart_claims
                        WHERE claim_id = :cartClaimId
                        """)
                .param("cartClaimId", cartClaimId)
                .query(JdbcCartClaimRepository::mapClaim)
                .optional();
    }

    @Override
    public Optional<CartClaim> findByCartId(UUID cartId) {
        return jdbcClient.sql("""
                        SELECT
                            claim_id,
                            cart_id,
                            member_id,
                            claimed_at
                        FROM ec.cart_claims
                        WHERE cart_id = :cartId
                        """)
                .param("cartId", cartId)
                .query(JdbcCartClaimRepository::mapClaim)
                .optional();
    }

    @Override
    public CartClaim save(CartClaim cartClaim) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Cart claim insert requires a write transaction");
        }
        int inserted = jdbcClient.sql("""
                        INSERT INTO ec.cart_claims (claim_id, cart_id, member_id, claimed_at)
                        SELECT :claimId, id, owner_member_id, :claimedAt
                        FROM ec.carts
                        WHERE id = :cartId AND owner_member_id = :memberId AND state = 'CLAIMED'
                          AND capability_hash IS NULL AND capability_key_version IS NULL
                        """)
                .param("claimId", cartClaim.id())
                .param("claimedAt", OffsetDateTime.ofInstant(cartClaim.claimedAt(), ZoneOffset.UTC))
                .param("cartId", cartClaim.cartId())
                .param("memberId", cartClaim.memberId())
                .update();
        if (inserted != 1) {
            throw new IllegalStateException("Confirmed cart ownership is required");
        }
        return cartClaim;
    }

    private static CartClaim mapClaim(ResultSet row, int rowNumber) throws SQLException {
        return new CartClaim(row.getObject("claim_id", UUID.class), row.getObject("cart_id", UUID.class),
                row.getObject("member_id", UUID.class),
                row.getObject("claimed_at", OffsetDateTime.class).toInstant());
    }
}
