package com.netakiryosuke.member.infrastructure.identity;

import com.netakiryosuke.member.application.port.IdentityLinkRepository;
import com.netakiryosuke.member.application.port.contract.VerifiedIdentity;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcIdentityLinkRepository implements IdentityLinkRepository {
    private final JdbcClient jdbcClient;

    JdbcIdentityLinkRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public void link(VerifiedIdentity identity, UUID memberId) {
        int rows = jdbcClient.sql("""
                INSERT INTO identity_link (issuer, subject, member_id)
                VALUES (:issuer, :subject, :memberId)
                """)
                .param("issuer", identity.issuer()).param("subject", identity.subject())
                .param("memberId", memberId).update();
        if (rows != 1) {
            throw new IllegalStateException("認証対応を保存できません");
        }
    }

    @Override
    public UUID resolve(VerifiedIdentity identity) {
        return jdbcClient.sql("SELECT member_id FROM identity_link WHERE issuer = :issuer AND subject = :subject")
                .param("issuer", identity.issuer()).param("subject", identity.subject())
                .query(UUID.class).single();
    }
}
