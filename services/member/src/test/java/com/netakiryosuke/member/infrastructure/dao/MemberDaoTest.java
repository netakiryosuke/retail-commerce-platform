package com.netakiryosuke.member.infrastructure.dao;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.exception.MemberCodeConflictException;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

class MemberDaoTest {
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement =
            Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final MemberDao memberDao = new MemberDao(jdbcClient);
    private final Member.Provisional provisional = new Member.Provisional(UUID.randomUUID(), UUID.randomUUID(),
            0, new Consent("v1", Instant.EPOCH));
    private final Profile profile = new Profile("名", "カナ", LocalDate.of(2000, 1, 1), "000", "住所", null);

    @Test
    @DisplayName("会員テーブルから氏名と任意項目を含む一行を読み取る")
    void select() throws Exception {
        // Given
        ResultSet resultSet = Mockito.mock(ResultSet.class);
        Mockito.when(resultSet.getObject("id", UUID.class)).thenReturn(provisional.id());
        Mockito.when(resultSet.getObject("code", UUID.class)).thenReturn(provisional.code());
        Mockito.when(resultSet.getString("status")).thenReturn("FULL");
        Mockito.when(resultSet.getString("name")).thenReturn(profile.name());
        Mockito.when(resultSet.getString("kana")).thenReturn(profile.kana());
        Mockito.when(resultSet.getObject("birth_date", LocalDate.class)).thenReturn(profile.birthDate());
        Mockito.when(resultSet.getString("phone")).thenReturn(profile.phone());
        Mockito.when(resultSet.getString("address")).thenReturn(profile.address());
        JdbcClient.MappedQuerySpec<MemberDao.MemberRow> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<MemberDao.MemberRow>>any())).thenAnswer(invocation -> {
            RowMapper<MemberDao.MemberRow> mapper = invocation.getArgument(0);
            MemberDao.MemberRow mapped = mapper.mapRow(resultSet, 0);
            Mockito.when(query.optional()).thenReturn(Optional.of(mapped));
            return query;
        });
        // When
        Optional<MemberDao.MemberRow> result = memberDao.selectById(provisional.id());
        // Then
        Assertions.assertThat(result).contains(new MemberDao.MemberRow(provisional.id(), provisional.code(), 0,
                "FULL", profile.name(), profile.kana(), profile.birthDate(), profile.phone(),
                profile.address(), null));
        Mockito.verify(statement).param("id", provisional.id());
    }

    @Test
    @DisplayName("更新用照会は会員行の排他ロックを取得する")
    void selectForUpdate() {
        // Given
        JdbcClient.MappedQuerySpec<MemberDao.MemberRow> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<MemberDao.MemberRow>>any())).thenReturn(query);
        Mockito.when(query.optional()).thenReturn(Optional.empty());
        // When
        Optional<MemberDao.MemberRow> result = memberDao.selectByIdForUpdate(provisional.id());
        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verify(jdbcClient).sql(Mockito.contains("WHERE id = :id FOR UPDATE"));
        Mockito.verify(statement).param("id", provisional.id());
    }

    @Test
    @DisplayName("仮登録は識別子とコードを束縛して一行を挿入する")
    void insertProvisional() {
        // Given
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(1);
        // When
        memberDao.insert(provisional);
        // Then
        Mockito.verify(jdbcClient).sql(Mockito.contains("VALUES (:id, :code, 'PROVISIONAL', 0)"));
        Mockito.verify(statement).param("id", provisional.id());
        Mockito.verify(statement).param("code", provisional.code());
        Mockito.verify(statement).update();
    }

    @Test
    @DisplayName("会員コードの一意制約による未挿入を競合として返す")
    void codeConflict() {
        // Given
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(0);
        // When
        // Then
        Assertions.assertThatThrownBy(() -> memberDao.insert(provisional)).isInstanceOf(MemberCodeConflictException.class);
    }

    @Test
    @DisplayName("直接本登録は任意項目を含むプロフィールを束縛する")
    void insertFull() {
        // Given
        Member.Full member = new Member.Full(provisional.id(), provisional.code(), 0,
                provisional.registrationConsent(), profile);
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(1);
        // When
        memberDao.insert(member);
        // Then
        Mockito.verify(statement).param("name", profile.name());
        Mockito.verify(statement).param("kana", profile.kana());
        Mockito.verify(statement).param("birthDate", profile.birthDate());
        Mockito.verify(statement).param("phone", profile.phone());
        Mockito.verify(statement).param("address", profile.address());
        Mockito.verify(statement).param("gender", profile.gender());
    }

    @Test
    @DisplayName("昇格更新は期待版を指定し更新行がない場合は拒否する")
    void promotionConflict() {
        // Given
        Member.Full promoted = provisional.promote(0, profile);
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(0);
        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> memberDao.updatePromotion(promoted));
        Mockito.verify(statement).param("expected", 0L);
        Mockito.verify(statement).param("id", provisional.id());
        Mockito.verify(statement).param("code", provisional.code());
        Mockito.verify(jdbcClient).sql(Mockito.contains("status = 'PROVISIONAL' AND version = :expected"));
    }

    @Test
    @DisplayName("旧スキーマ対応DAOで退会済み会員のSQLを組み立てない")
    void rejectWithdrawnWrites() {
        // Given
        Member.Withdrawn withdrawn = provisional.withdraw(0, Instant.EPOCH);

        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> memberDao.insert(withdrawn));
        Assertions.assertThatIllegalStateException().isThrownBy(() -> memberDao.update(withdrawn));
        Mockito.verifyNoInteractions(jdbcClient);
    }

}
