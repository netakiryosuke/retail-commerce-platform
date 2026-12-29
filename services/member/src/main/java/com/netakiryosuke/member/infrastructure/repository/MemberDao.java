package com.netakiryosuke.member.infrastructure.repository;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.exception.MemberCodeConflictException;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class MemberDao {
    private final JdbcClient jdbcClient;

    MemberDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    Optional<Member> findById(UUID id) {
        return jdbcClient.sql("""
                SELECT members.code, members.version, members.status, members.name, members.kana,
                       members.birth_date, members.phone, members.address, members.gender,
                       registration_consent.terms_version, registration_consent.accepted_at,
                       registration_consent.newsletter, registration_consent.direct_mail
                FROM members
                INNER JOIN registration_consent ON registration_consent.member_id = members.id
                WHERE members.id = :id
                """).param("id", id)
                .<Member>query((resultSet, rowNumber) -> {
                    UUID code = resultSet.getObject("code", UUID.class);
                    long version = resultSet.getLong("version");
                    Consent consent = new Consent(resultSet.getString("terms_version"),
                            resultSet.getTimestamp("accepted_at").toInstant(), resultSet.getBoolean("newsletter"),
                            resultSet.getBoolean("direct_mail"));
                    return switch (resultSet.getString("status")) {
                        case "PROVISIONAL" -> new Member.Provisional(id, code, version, consent);
                        case "FULL" -> new Member.Full(id, code, version, consent,
                                new Profile(resultSet.getString("name"), resultSet.getString("kana"),
                                        resultSet.getObject("birth_date", LocalDate.class), resultSet.getString("phone"),
                                        resultSet.getString("address"), resultSet.getString("gender")));
                        default -> throw new IllegalStateException("不明な会員状態です");
                    };
                }).optional();
    }

    void insert(Member member) {
        JdbcClient.StatementSpec insert = switch (member) {
            case Member.Provisional provisional -> jdbcClient.sql("""
                    INSERT INTO members (id, code, status, version)
                    VALUES (:id, :code, 'PROVISIONAL', 0) ON CONFLICT (code) DO NOTHING
                    """);
            case Member.Full full -> withProfile(jdbcClient.sql("""
                    INSERT INTO members
                        (id, code, status, version, name, kana, birth_date, phone, address, gender)
                    VALUES (:id, :code, 'FULL', 0, :name, :kana, :birthDate, :phone, :address, :gender)
                    ON CONFLICT (code) DO NOTHING
                    """), full.profile());
        };
        int rows = insert.param("id", member.id()).param("code", member.code()).update();
        if (rows == 0) {
            throw new MemberCodeConflictException();
        }
    }

    void insertConsent(UUID memberId, Consent consent) {
        int recorded = jdbcClient.sql("""
                INSERT INTO registration_consent
                    (member_id, terms_version, accepted_at, newsletter, direct_mail)
                VALUES (:memberId, :termsVersion, :acceptedAt, :newsletter, :directMail)
                """).param("memberId", memberId).param("termsVersion", consent.termsVersion())
                .param("acceptedAt", Timestamp.from(consent.acceptedAt()))
                .param("newsletter", consent.newsletter()).param("directMail", consent.directMail()).update();
        if (recorded != 1) {
            throw new IllegalStateException("同意を記録できません");
        }
    }

    void savePromotion(Member.Full promoted) {
        int rows = withProfile(jdbcClient.sql("""
                UPDATE members
                SET status = 'FULL', version = version + 1, name = :name, kana = :kana,
                    birth_date = :birthDate, phone = :phone, address = :address, gender = :gender
                WHERE id = :id AND code = :code AND status = 'PROVISIONAL' AND version = :expected
                """), promoted.profile()).param("id", promoted.id())
                .param("code", promoted.code()).param("expected", promoted.version() - 1).update();
        if (rows != 1) {
            throw new IllegalStateException("会員情報を再取得してください");
        }
    }

    private JdbcClient.StatementSpec withProfile(JdbcClient.StatementSpec sql, Profile profile) {
        return sql.param("name", profile.name()).param("kana", profile.kana())
                .param("birthDate", profile.birthDate()).param("phone", profile.phone())
                .param("address", profile.address()).param("gender", profile.gender());
    }
}
