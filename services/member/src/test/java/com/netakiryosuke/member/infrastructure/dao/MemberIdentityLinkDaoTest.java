package com.netakiryosuke.member.infrastructure.dao;

import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.simple.JdbcClient;

class MemberIdentityLinkDaoTest {
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement =
            Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final MemberIdentityLinkDao memberIdentityLinkDao = new MemberIdentityLinkDao(jdbcClient);
    private final UUID memberId = UUID.randomUUID();
    private final MemberIdentityLink link = new MemberIdentityLink("issuer", "subject", memberId);

    @Test
    @DisplayName("発行者と主体の組から会員IDを解決する")
    void resolve() {
        // Given
        JdbcClient.MappedQuerySpec<UUID> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(UUID.class)).thenReturn(query);
        Mockito.when(query.optional()).thenReturn(Optional.of(memberId));
        // When
        Optional<UUID> result = memberIdentityLinkDao.selectMemberIdByIssuerAndSubject(link.issuer(), link.subject());
        // Then
        Assertions.assertThat(result).contains(memberId);
        Mockito.verify(statement).param("issuer", link.issuer());
        Mockito.verify(statement).param("subject", link.subject());
    }

    @Test
    @DisplayName("発行者と主体を会員IDに紐付ける")
    void link() {
        // Given
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(1);
        // When
        memberIdentityLinkDao.insert(link);
        // Then
        Mockito.verify(statement).param("issuer", link.issuer());
        Mockito.verify(statement).param("subject", link.subject());
        Mockito.verify(statement).param("memberId", memberId);
    }

    @Test
    @DisplayName("認証対応が記録されなければ処理を失敗させる")
    void linkFailed() {
        // Given
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(0);
        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> memberIdentityLinkDao.insert(link));
    }
}
