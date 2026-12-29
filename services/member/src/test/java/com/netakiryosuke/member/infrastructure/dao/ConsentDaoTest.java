package com.netakiryosuke.member.infrastructure.dao;

import com.netakiryosuke.member.domain.valueobject.Consent;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

class ConsentDaoTest {
    private final JdbcClient jdbc = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement =
            Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final ConsentDao dao = new ConsentDao(jdbc);
    private final UUID id = UUID.randomUUID();
    private final Consent consent = new Consent("v1", Instant.EPOCH, true, false);

    @Test
    @DisplayName("保存済み同意の時刻と任意同意を復元する")
    void select() throws Exception {
        // Given
        ResultSet row = Mockito.mock(ResultSet.class);
        Mockito.when(row.getString("terms_version")).thenReturn(consent.termsVersion());
        Mockito.when(row.getTimestamp("accepted_at")).thenReturn(Timestamp.from(consent.acceptedAt()));
        Mockito.when(row.getBoolean("newsletter")).thenReturn(consent.newsletter());
        JdbcClient.MappedQuerySpec<Consent> query = Mockito.mock();
        Mockito.when(jdbc.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<Consent>>any())).thenAnswer(invocation -> {
            RowMapper<Consent> mapper = invocation.getArgument(0);
            Consent mapped = mapper.mapRow(row, 0);
            Mockito.when(query.optional()).thenReturn(Optional.of(mapped));
            return query;
        });
        // When
        Optional<Consent> result = dao.selectByMemberId(id);
        // Then
        Assertions.assertThat(result).contains(consent);
        Mockito.verify(statement).param("memberId", id);
    }

    @Test
    @DisplayName("同意の版・時刻・任意同意を会員IDに紐付けて記録する")
    void insert() {
        // Given
        Mockito.when(jdbc.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(1);
        // When
        dao.insert(id, consent);
        // Then
        Mockito.verify(jdbc).sql(Mockito.contains("INSERT INTO registration_consent"));
        Mockito.verify(statement).param("memberId", id);
        Mockito.verify(statement).param("termsVersion", consent.termsVersion());
        Mockito.verify(statement).param("acceptedAt", Timestamp.from(consent.acceptedAt()));
        Mockito.verify(statement).param("newsletter", consent.newsletter());
        Mockito.verify(statement).param("directMail", consent.directMail());
    }

    @Test
    @DisplayName("同意を記録できなければ処理を失敗させる")
    void insertFailed() {
        // Given
        Mockito.when(jdbc.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(0);
        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> dao.insert(id, consent));
    }
}
