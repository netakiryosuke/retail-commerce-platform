package com.netakiryosuke.member.infrastructure.repository;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.exception.MemberCodeConflict;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcMemberRepository implements MemberRepository {
    private final JdbcClient jdbc;

    JdbcMemberRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Member> findById(UUID id) {
        return jdbc.sql("""
                SELECT m.*, c.terms_version, c.accepted_at, c.newsletter, c.direct_mail
                FROM member.members m
                JOIN member.registration_consent c ON c.member_id = m.id
                WHERE m.id = ?
                """).param(id)
                .<Member>query((rs, row) -> {
                    UUID code = rs.getObject("code", UUID.class);
                    long version = rs.getLong("version");
                    Consent consent = new Consent(rs.getString("terms_version"),
                            rs.getTimestamp("accepted_at").toInstant(), rs.getBoolean("newsletter"),
                            rs.getBoolean("direct_mail"));
                    return switch (rs.getString("status")) {
                        case "PROVISIONAL" -> new Member.Provisional(id, code, version, consent);
                        case "FULL" -> new Member.Full(id, code, version, consent,
                                new Profile(rs.getString("name"), rs.getString("kana"),
                                        rs.getObject("birth_date", LocalDate.class), rs.getString("phone"),
                                        rs.getString("address"), rs.getString("gender")));
                        default -> throw new IllegalStateException("不明な会員状態です");
                    };
                }).optional();
    }

    @Override
    public Member save(Member member) {
        if (member.version() == 0) {
            insert(member);
        } else if (member instanceof Member.Full promoted) {
            savePromotion(promoted);
        } else {
            throw new IllegalStateException("仮会員の更新は対象外です");
        }
        return member;
    }

    private void insert(Member member) {
        JdbcClient.StatementSpec insert = switch (member) {
            case Member.Provisional provisional -> jdbc.sql("""
                    INSERT INTO member.members (id, code, status, version)
                    VALUES (:id, :code, 'PROVISIONAL', 0) ON CONFLICT (code) DO NOTHING
                    """);
            case Member.Full full -> withProfile(jdbc.sql("""
                    INSERT INTO member.members
                        (id, code, status, version, name, kana, birth_date, phone, address, gender)
                    VALUES (:id, :code, 'FULL', 0, :name, :kana, :birthDate, :phone, :address, :gender)
                    ON CONFLICT (code) DO NOTHING
                    """), full.profile());
        };
        int rows = insert.param("id", member.id()).param("code", member.code()).update();
        if (rows == 0) {
            throw new MemberCodeConflict();
        }
        Consent consent = member.registrationConsent();
        int recorded = jdbc.sql("""
                INSERT INTO member.registration_consent
                    (member_id, terms_version, accepted_at, newsletter, direct_mail)
                VALUES (?, ?, ?, ?, ?)
                """).params(member.id(), consent.termsVersion(), Timestamp.from(consent.acceptedAt()),
                        consent.newsletter(), consent.directMail()).update();
        if (recorded != 1) {
            throw new IllegalStateException("同意を記録できません");
        }
    }

    private void savePromotion(Member.Full promoted) {
        int rows = withProfile(jdbc.sql("""
                UPDATE member.members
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
