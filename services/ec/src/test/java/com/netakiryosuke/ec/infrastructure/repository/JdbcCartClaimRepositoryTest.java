package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.CartClaim;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

class JdbcCartClaimRepositoryTest {
    private final UUID claimId = UUID.randomUUID();
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement = Mockito.mock(JdbcClient.StatementSpec.class);
    private final JdbcClient.MappedQuerySpec<CartClaim> query = Mockito.mock();
    private final JdbcCartClaimRepository repository = new JdbcCartClaimRepository(jdbcClient);

    @Test
    @DisplayName("引継ぎの全Domain属性と確定時刻を保存行から復元する")
    void mapsStoredClaim() throws SQLException {
        // Given
        UUID cartId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        Instant claimedAt = Instant.parse("2027-01-01T00:00:00.123456Z");
        ResultSet row = Mockito.mock(ResultSet.class);
        Mockito.when(row.getObject("claim_id", UUID.class)).thenReturn(claimId);
        Mockito.when(row.getObject("cart_id", UUID.class)).thenReturn(cartId);
        Mockito.when(row.getObject("member_id", UUID.class)).thenReturn(memberId);
        Mockito.when(row.getObject("claimed_at", OffsetDateTime.class))
                .thenReturn(OffsetDateTime.ofInstant(claimedAt, ZoneOffset.UTC));
        stubStatement();
        Mockito.when(statement.query(Mockito.<RowMapper<CartClaim>>any())).thenAnswer(invocation -> {
            RowMapper<CartClaim> mapper = invocation.getArgument(0);
            Mockito.when(query.optional()).thenAnswer(ignored -> Optional.of(mapper.mapRow(row, 0)));
            return query;
        });

        // When
        Optional<CartClaim> result = repository.findById(claimId);

        // Then
        Assertions.assertThat(result).contains(new CartClaim(claimId, cartId, memberId, claimedAt));
        Mockito.verify(statement).param("cartClaimId", claimId);
    }

    @Test
    @DisplayName("存在しない引継ぎIDは空を返す")
    void missingClaimIsEmpty() {
        // Given
        stubStatement();
        Mockito.when(statement.query(Mockito.<RowMapper<CartClaim>>any())).thenReturn(query);
        Mockito.when(query.optional()).thenReturn(Optional.empty());

        // When
        Optional<CartClaim> result = repository.findById(claimId);

        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verify(statement).param("cartClaimId", claimId);
    }

    @Test
    @DisplayName("カートIDで引継ぎ結果を照会し別IDの場合は空を返す")
    void looksUpClaimByCartId() {
        // Given
        UUID cartId = UUID.randomUUID();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.param("cartId", cartId)).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<CartClaim>>any())).thenReturn(query);
        Mockito.when(query.optional()).thenReturn(Optional.empty());

        // When
        Optional<CartClaim> result = repository.findByCartId(cartId);

        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verify(statement).param("cartId", cartId);
    }

    @Test
    @DisplayName("書き込みTXがない場合に引継ぎ記録の保存を拒否する")
    void rejectsInsertWithoutTransaction() {
        // Given
        CartClaim cartClaim = new CartClaim(claimId, UUID.randomUUID(), UUID.randomUUID(), Instant.EPOCH);

        // When・Then
        Assertions.assertThatThrownBy(() -> repository.insert(cartClaim))
                .isInstanceOf(IllegalStateException.class);
        Mockito.verifyNoInteractions(jdbcClient);
    }

    private void stubStatement() {
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.param("cartClaimId", claimId)).thenReturn(statement);
    }
}
