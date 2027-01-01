package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.CartClaim;
import com.netakiryosuke.ec.domain.repository.CartClaimRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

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

    private static CartClaim mapClaim(ResultSet row, int rowNumber) throws SQLException {
        return new CartClaim(row.getObject("claim_id", UUID.class), row.getObject("cart_id", UUID.class),
                row.getObject("member_id", UUID.class),
                row.getObject("claimed_at", OffsetDateTime.class).toInstant());
    }
}
