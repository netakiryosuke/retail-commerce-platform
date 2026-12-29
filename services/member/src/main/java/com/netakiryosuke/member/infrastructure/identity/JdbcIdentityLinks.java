package com.netakiryosuke.member.infrastructure.identity;

import com.netakiryosuke.member.application.port.IdentityLinks;
import com.netakiryosuke.member.application.port.contract.VerifiedIdentity;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcIdentityLinks implements IdentityLinks {
    private final JdbcClient jdbc;

    JdbcIdentityLinks(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void link(VerifiedIdentity identity, UUID memberId) {
        int rows = jdbc.sql("INSERT INTO member.identity_link (issuer, subject, member_id) VALUES (?, ?, ?)")
                .params(identity.issuer(), identity.subject(), memberId).update();
        if (rows != 1) {
            throw new IllegalStateException("認証対応を保存できません");
        }
    }

    @Override
    public UUID resolve(VerifiedIdentity identity) {
        return jdbc.sql("SELECT member_id FROM member.identity_link WHERE issuer = ? AND subject = ?")
                .params(identity.issuer(), identity.subject()).query(UUID.class).single();
    }
}
