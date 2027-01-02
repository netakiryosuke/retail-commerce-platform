package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.Cart;
import com.netakiryosuke.ec.domain.entity.CartItem;
import com.netakiryosuke.ec.domain.valueobject.CartState;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.simple.JdbcClient;

class JdbcCartRepositoryTest {
    private final UUID cartId = UUID.randomUUID();
    private final UUID skuId = UUID.randomUUID();
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement = Mockito.mock(JdbcClient.StatementSpec.class);
    private final ResultSet rows = Mockito.mock(ResultSet.class);
    private final JdbcCartRepository repository = new JdbcCartRepository(jdbcClient);

    @Test
    @DisplayName("親と複数明細を同一結果から復元しカートIDのみで照会する")
    void mapsCartAndItems() throws SQLException {
        // Given
        UUID secondSkuId = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        stubQuery();
        Mockito.when(rows.next()).thenReturn(true, true, false);
        Mockito.when(rows.getObject("id", UUID.class)).thenReturn(cartId);
        Mockito.when(rows.getObject("owner_member_id", UUID.class)).thenReturn(owner);
        Mockito.when(rows.getString("state")).thenReturn("CLAIMED");
        Mockito.when(rows.getObject("version", Long.class)).thenReturn(4L);
        Mockito.when(rows.getObject("sku_id", UUID.class)).thenReturn(skuId, secondSkuId);
        Mockito.when(rows.getObject("quantity", Long.class)).thenReturn(2L, 4L);
        Mockito.when(rows.getObject("line_version", Long.class)).thenReturn(1L, 3L);

        // When
        Optional<Cart> result = repository.findById(cartId);

        // Then
        Assertions.assertThat(result).contains(new Cart(cartId, owner, CartState.CLAIMED, 4,
                List.of(new CartItem(skuId, 2, 1), new CartItem(secondSkuId, 4, 3))));
        Mockito.verify(statement).param("cartId", cartId);
        Mockito.verify(jdbcClient).sql(Mockito.anyString());
    }

    @Test
    @DisplayName("明細のないカートは空の明細一覧を持つDomainへ復元する")
    void mapsEmptyCart() throws SQLException {
        // Given
        stubQuery();
        Mockito.when(rows.next()).thenReturn(true, false);
        Mockito.when(rows.getObject("id", UUID.class)).thenReturn(cartId);
        Mockito.when(rows.getString("state")).thenReturn("ACTIVE");
        Mockito.when(rows.getObject("version", Long.class)).thenReturn(0L);
        Mockito.when(rows.getObject("sku_id", UUID.class)).thenReturn(null);

        // When
        Optional<Cart> result = repository.findById(cartId);

        // Then
        Assertions.assertThat(result).contains(new Cart(cartId, null, CartState.ACTIVE, 0, List.of()));
    }

    @Test
    @DisplayName("存在しないカートは空を返す")
    void missingCartIsEmpty() throws SQLException {
        // Given
        stubQuery();
        Mockito.when(rows.next()).thenReturn(false);

        // When
        Optional<Cart> result = repository.findById(cartId);

        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verify(statement).param("cartId", cartId);
    }

    @Test
    @DisplayName("親版より大きい明細版を含む不整合行を成功として復元しない")
    void rejectsInvalidStoredLineVersion() throws SQLException {
        // Given
        stubQuery();
        Mockito.when(rows.next()).thenReturn(true, false);
        Mockito.when(rows.getObject("id", UUID.class)).thenReturn(cartId);
        Mockito.when(rows.getString("state")).thenReturn("ACTIVE");
        Mockito.when(rows.getObject("version", Long.class)).thenReturn(0L);
        Mockito.when(rows.getObject("sku_id", UUID.class)).thenReturn(skuId);
        Mockito.when(rows.getObject("quantity", Long.class)).thenReturn(1L);
        Mockito.when(rows.getObject("line_version", Long.class)).thenReturn(1L);

        // When・Then
        Assertions.assertThatThrownBy(() -> repository.findById(cartId))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Cart line version exceeds cart version");
    }

    @Test
    @DisplayName("書き込みTXがない場合はカートロック・登録・明細書き込みを拒否する")
    void requiresWriteTransaction() {
        // Given
        Cart cart = Cart.owned(UUID.fromString("018f0000-0000-7000-8000-000000000001"), UUID.randomUUID());
        Cart changed = cart.addItem(skuId, 1, 0);
        Instant updatedAt = Instant.EPOCH;

        // When・Then
        Assertions.assertThatThrownBy(() -> repository.findByIdForUpdate(cart.id()))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> repository.insertOwned(cart, updatedAt))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> repository.updateItems(cart, changed, updatedAt))
                .isInstanceOf(IllegalStateException.class);
        Mockito.verifyNoInteractions(jdbcClient);
    }

    private void stubQuery() {
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.param("cartId", cartId)).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<ResultSetExtractor<Optional<Cart>>>any())).thenAnswer(invocation -> {
            ResultSetExtractor<Optional<Cart>> extractor = invocation.getArgument(0);
            return extractor.extractData(rows);
        });
    }
}
