package com.netakiryosuke.member.infrastructure.dao;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.exception.MemberCodeConflictException;
import com.netakiryosuke.member.domain.valueobject.Profile;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class MemberDao {
    private final JdbcClient jdbcClient;

    public MemberDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public record MemberRow(UUID id, UUID code, long version, String status, String name, String kana,
                            LocalDate birthDate, String phone, String address, String gender) {
        @Override
        public String toString() {
            return "MemberRow[redacted]";
        }
    }

    public Optional<MemberRow> selectById(UUID id) {
        return selectRow(jdbcClient.sql("""
                SELECT id, code, version, status, name, kana, birth_date, phone, address, gender
                FROM members WHERE id = :id
                """), id);
    }

    public Optional<MemberRow> selectByIdForUpdate(UUID id) {
        return selectRow(jdbcClient.sql("""
                SELECT id, code, version, status, name, kana, birth_date, phone, address, gender
                FROM members WHERE id = :id FOR UPDATE
                """), id);
    }

    private Optional<MemberRow> selectRow(JdbcClient.StatementSpec statement, UUID id) {
        return statement.param("id", id)
                .query((resultSet, rowNumber) -> new MemberRow(
                        resultSet.getObject("id", UUID.class), resultSet.getObject("code", UUID.class),
                        resultSet.getLong("version"), resultSet.getString("status"),
                        resultSet.getString("name"), resultSet.getString("kana"),
                        resultSet.getObject("birth_date", LocalDate.class), resultSet.getString("phone"),
                        resultSet.getString("address"), resultSet.getString("gender"))).optional();
    }

    public void insert(Member member) {
        JdbcClient.StatementSpec insert = switch (member) {
            case Member.Provisional provisional -> jdbcClient.sql("""
                    INSERT INTO members (id, code, status, version)
                    VALUES (:id, :code, 'PROVISIONAL', 0) ON CONFLICT (code) DO NOTHING
                    """);
            case Member.Full full -> jdbcClient.sql("""
                    INSERT INTO members
                        (id, code, status, version, name, kana, birth_date, phone, address, gender)
                    VALUES (:id, :code, 'FULL', 0, :name, :kana, :birthDate, :phone, :address, :gender)
                    ON CONFLICT (code) DO NOTHING
                    """)
                    .param("name", full.profile().name()).param("kana", full.profile().kana())
                    .param("birthDate", full.profile().birthDate()).param("phone", full.profile().phone())
                    .param("address", full.profile().address()).param("gender", full.profile().gender());
            case Member.Withdrawn withdrawn -> throw new IllegalStateException("退会保存は未配備です");
        };
        int rows = insert.param("id", member.id()).param("code", member.code()).update();
        if (rows == 0) {
            throw new MemberCodeConflictException();
        }
    }

    public void updatePromotion(Member.Full promoted) {
        Profile profile = promoted.profile();
        int rows = jdbcClient.sql("""
                UPDATE members
                SET status = 'FULL', version = version + 1, name = :name, kana = :kana,
                    birth_date = :birthDate, phone = :phone, address = :address, gender = :gender
                WHERE id = :id AND code = :code AND status = 'PROVISIONAL' AND version = :expected
                """).param("name", profile.name()).param("kana", profile.kana())
                .param("birthDate", profile.birthDate()).param("phone", profile.phone())
                .param("address", profile.address()).param("gender", profile.gender())
                .param("id", promoted.id())
                .param("code", promoted.code()).param("expected", promoted.version() - 1).update();
        if (rows != 1) {
            throw new IllegalStateException("会員情報を再取得してください");
        }
    }

    public void update(Member member) {
        JdbcClient.StatementSpec statement = switch (member) {
            case Member.Provisional provisional -> jdbcClient.sql("""
                    UPDATE members SET version = version + 1
                    WHERE id = :id AND code = :code AND status = 'PROVISIONAL' AND version = :expected
                    """);
            case Member.Full full -> jdbcClient.sql("""
                    UPDATE members
                    SET version = version + 1, name = :name, kana = :kana,
                        phone = :phone, address = :address, gender = :gender
                    WHERE id = :id AND code = :code AND status = 'FULL'
                        AND version = :expected AND birth_date = :birthDate
                    """)
                    .param("name", full.profile().name())
                    .param("kana", full.profile().kana())
                    .param("phone", full.profile().phone())
                    .param("address", full.profile().address())
                    .param("gender", full.profile().gender())
                    .param("birthDate", full.profile().birthDate());
            case Member.Withdrawn withdrawn -> throw new IllegalStateException("退会保存は未配備です");
        };
        int rows = statement
                .param("id", member.id())
                .param("code", member.code())
                .param("expected", member.version() - 1).update();
        if (rows != 1) {
            throw new IllegalStateException("会員情報を再取得してください");
        }
    }
}
