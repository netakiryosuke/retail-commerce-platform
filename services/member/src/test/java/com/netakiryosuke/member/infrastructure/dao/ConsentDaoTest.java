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
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement =
            Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final ConsentDao consentDao = new ConsentDao(jdbcClient);
    private final UUID memberId = UUID.randomUUID();
    private final Consent consent = new Consent("v1", Instant.EPOCH, true, false);

    @Test
    @DisplayName("保存済み同意の時刻と任意同意を復元する")
    void select() throws Exception {
        // Given
        ResultSet resultSet = Mockito.mock(ResultSet.class);
        Mockito.when(resultSet.getString("terms_version")).thenReturn(consent.termsVersion());
        Mockito.when(resultSet.getTimestamp("accepted_at")).thenReturn(Timestamp.from(consent.acceptedAt()));
        Mockito.when(resultSet.getBoolean("newsletter")).thenReturn(consent.newsletter());
        JdbcClient.MappedQuerySpec<Consent> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<Consent>>any())).thenAnswer(invocation -> {
            RowMapper<Consent> mapper = invocation.getArgument(0);
            Consent mapped = mapper.mapRow(resultSet, 0);
            Mockito.when(query.optional()).thenReturn(Optional.of(mapped));
            return query;
        });
        // When
        Optional<Consent> result = consentDao.selectByMemberId(memberId);
        // Then
        Assertions.assertThat(result).contains(consent);
        Mockito.verify(statement).param("memberId", memberId);
    }

    @Test
    @DisplayName("同意の版・時刻・任意同意を会員IDに紐付けて記録する")
    void insert() {
        // Given
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(1);
        // When
        consentDao.insert(memberId, consent);
        // Then
        Mockito.verify(jdbcClient).sql(Mockito.contains("INSERT INTO registration_consents"));
        Mockito.verify(statement).param("memberId", memberId);
        Mockito.verify(statement).param("termsVersion", consent.termsVersion());
        Mockito.verify(statement).param("acceptedAt", Timestamp.from(consent.acceptedAt()));
        Mockito.verify(statement).param("newsletter", consent.newsletter());
        Mockito.verify(statement).param("directMail", consent.directMail());
    }

    @Test
    @DisplayName("同意を記録できなければ処理を失敗させる")
    void insertFailed() {
        // Given
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(0);
        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> consentDao.insert(memberId, consent));
    }
}
