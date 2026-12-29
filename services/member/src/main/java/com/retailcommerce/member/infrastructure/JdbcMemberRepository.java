package com.retailcommerce.member.infrastructure;

import com.retailcommerce.member.domain.Consent;
import com.retailcommerce.member.domain.Member;
import com.retailcommerce.member.domain.MemberRepository;
import com.retailcommerce.member.domain.Profile;
import java.sql.Timestamp;
import java.time.LocalDate;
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
    public Member get(UUID id) {
        return jdbc.sql("SELECT * FROM member.members WHERE id = ?").param(id)
                .<Member>query((rs, row) -> {
                    UUID code = rs.getObject("code", UUID.class);
                    long version = rs.getLong("version");
                    return switch (rs.getString("status")) {
                        case "PROVISIONAL" -> new Member.Provisional(id, code, version);
                        case "FULL" -> new Member.Full(id, code, version,
                                new Profile(rs.getString("name"), rs.getString("kana"),
                                        rs.getObject("birth_date", LocalDate.class), rs.getString("phone"),
                                        rs.getString("address"), rs.getString("gender")));
                        default -> throw new IllegalStateException("不明な会員状態です");
                    };
                }).single();
    }

    @Override
    public boolean insert(Member member, Consent consent) {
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
            return false;
        }
        int recorded = jdbc.sql("""
                INSERT INTO member.registration_consent
                    (member_id, terms_version, accepted_at, newsletter, direct_mail)
                VALUES (?, ?, ?, ?, ?)
                """).params(member.id(), consent.termsVersion(), Timestamp.from(consent.acceptedAt()),
                        consent.newsletter(), consent.directMail()).update();
        if (recorded != 1) {
            throw new IllegalStateException("同意を記録できません");
        }
        return true;
    }

    @Override
    public void savePromotion(Member.Full promoted) {
        int rows = withProfile(jdbc.sql("""
                UPDATE member.members
                SET status = 'FULL', version = version + 1, name = :name, kana = :kana,
                    birth_date = :birthDate, phone = :phone, address = :address, gender = :gender
                WHERE id = :id AND status = 'PROVISIONAL' AND version = :expected
                """), promoted.profile()).param("id", promoted.id())
                .param("expected", promoted.version() - 1).update();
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
