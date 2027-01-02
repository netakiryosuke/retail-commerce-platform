package com.netakiryosuke.member.infrastructure.dao;

import com.netakiryosuke.member.domain.valueobject.Consent;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ConsentDao {
    private final JdbcClient jdbcClient;

    public ConsentDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<Consent> selectByMemberId(UUID memberId) {
        return jdbcClient.sql("""
                SELECT terms_version, accepted_at, newsletter, direct_mail
                FROM registration_consents WHERE member_id = :memberId
                """).param("memberId", memberId)
                .query((resultSet, rowNumber) -> new Consent(resultSet.getString("terms_version"),
                        resultSet.getTimestamp("accepted_at").toInstant(), resultSet.getBoolean("newsletter"),
                        resultSet.getBoolean("direct_mail"))).optional();
    }

    public void insert(UUID memberId, Consent consent) {
        int recorded = jdbcClient.sql("""
                INSERT INTO registration_consents
                    (member_id, terms_version, accepted_at, newsletter, direct_mail)
                VALUES (:memberId, :termsVersion, :acceptedAt, :newsletter, :directMail)
                """).param("memberId", memberId).param("termsVersion", consent.termsVersion())
                .param("acceptedAt", Timestamp.from(consent.acceptedAt()))
                .param("newsletter", consent.newsletter()).param("directMail", consent.directMail()).update();
        if (recorded != 1) {
            throw new IllegalStateException("同意を記録できません");
        }
    }

    public void updateMarketing(UUID memberId, Consent consent) {
        int rows = jdbcClient.sql("""
                UPDATE registration_consents SET newsletter = :newsletter, direct_mail = :directMail
                WHERE member_id = :memberId AND terms_version = :termsVersion AND accepted_at = :acceptedAt
                """)
                .param("memberId", memberId)
                .param("termsVersion", consent.termsVersion())
                .param("acceptedAt", Timestamp.from(consent.acceptedAt()))
                .param("newsletter", consent.newsletter())
                .param("directMail", consent.directMail()).update();
        if (rows != 1) {
            throw new IllegalStateException("同意を変更できません");
        }
    }

    public void insertMarketingHistory(UUID id, UUID memberId, String channel, boolean granted,
                                       Instant changedAt, long memberVersion) {
        int rows = jdbcClient.sql("""
                INSERT INTO marketing_consent_histories (id, member_id, channel, granted, changed_at, member_version)
                VALUES (:id, :memberId, :channel, :granted, :changedAt, :memberVersion)
                """)
                .param("id", id)
                .param("memberId", memberId)
                .param("channel", channel)
                .param("granted", granted)
                .param("changedAt", Timestamp.from(changedAt))
                .param("memberVersion", memberVersion).update();
        if (rows != 1) {
            throw new IllegalStateException("販促同意履歴を記録できません");
        }
    }
}
