package com.netakiryosuke.member.infrastructure.dao;

import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class MemberIdentityLinkDao {
    private final JdbcClient jdbcClient;

    public MemberIdentityLinkDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<UUID> selectMemberIdByIssuerAndSubject(String issuer, String subject) {
        return jdbcClient.sql("""
                SELECT member_id FROM identity_links WHERE issuer = :issuer AND subject = :subject
                """).param("issuer", issuer).param("subject", subject).query(UUID.class).optional();
    }

    public Optional<MemberIdentityLink> selectByMemberId(UUID memberId) {
        return jdbcClient.sql("""
                SELECT
                    issuer,
                    subject,
                    member_id
                FROM identity_links
                WHERE member_id = :memberId
                """)
                .param("memberId", memberId)
                .query((resultSet, rowNumber) -> new MemberIdentityLink(
                        resultSet.getString("issuer"), resultSet.getString("subject"),
                        resultSet.getObject("member_id", UUID.class))).optional();
    }

    public void insert(MemberIdentityLink link) {
        int rows = jdbcClient.sql("""
                INSERT INTO identity_links (issuer, subject, member_id)
                VALUES (:issuer, :subject, :memberId)
                """).param("issuer", link.issuer()).param("subject", link.subject())
                .param("memberId", link.memberId()).update();
        if (rows != 1) {
            throw new IllegalStateException("認証対応を保存できません");
        }
    }
}
