package com.netakiryosuke.member.infrastructure.identity;

import com.netakiryosuke.member.application.port.contract.VerifiedIdentity;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.simple.JdbcClient;

class JdbcIdentityLinkRepositoryTest {
    private final JdbcClient jdbc = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement =
            Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final JdbcIdentityLinkRepository repository = new JdbcIdentityLinkRepository(jdbc);
    private final VerifiedIdentity identity = new VerifiedIdentity("issuer", "subject");
    private final UUID id = UUID.randomUUID();

    @Test
    @DisplayName("発行者と主体の組から会員IDを解決する")
    void resolve() {
        // Given
        JdbcClient.MappedQuerySpec<UUID> query = Mockito.mock();
        Mockito.when(jdbc.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(UUID.class)).thenReturn(query);
        Mockito.when(query.single()).thenReturn(id);
        // When
        UUID result = repository.resolve(identity);
        // Then
        Assertions.assertThat(result).isEqualTo(id);
        Mockito.verify(statement).param("issuer", identity.issuer());
        Mockito.verify(statement).param("subject", identity.subject());
    }

    @Test
    @DisplayName("発行者と主体を会員IDに紐付ける")
    void link() {
        // Given
        Mockito.when(jdbc.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(1);
        // When
        repository.link(identity, id);
        // Then
        Mockito.verify(statement).param("issuer", identity.issuer());
        Mockito.verify(statement).param("subject", identity.subject());
        Mockito.verify(statement).param("memberId", id);
    }

    @Test
    @DisplayName("認証対応が記録されなければ処理を失敗させる")
    void linkFailed() {
        // Given
        Mockito.when(jdbc.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(0);
        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> repository.link(identity, id));
    }
}
