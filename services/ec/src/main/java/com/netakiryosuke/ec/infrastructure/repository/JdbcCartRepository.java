package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.Cart;
import com.netakiryosuke.ec.domain.entity.CartItem;
import com.netakiryosuke.ec.domain.repository.CartRepository;
import com.netakiryosuke.ec.domain.valueobject.CartState;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcCartRepository implements CartRepository {
    private final JdbcClient jdbcClient;

    public JdbcCartRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public Optional<Cart> findById(UUID cartId) {
        // 残存する明細と親の版を別SELECTで取得すると、変更を跨いだCheckoutの根拠になり得る。
        return jdbcClient
                .sql("""
                        SELECT
                            carts.id,
                            carts.owner_member_id,
                            carts.state,
                            carts.version,
                            cart_items.sku_id,
                            cart_items.quantity,
                            cart_items.line_version
                        FROM ec.carts
                        LEFT JOIN ec.cart_items ON carts.id = cart_items.cart_id
                        WHERE carts.id = :cartId
                        ORDER BY cart_items.sku_id
                        """)
                .param("cartId", cartId)
                .query(JdbcCartRepository::mapCart);
    }

    private static Optional<Cart> mapCart(ResultSet rows) throws SQLException {
        if (!rows.next()) {
            return Optional.empty();
        }
        UUID id = rows.getObject("id", UUID.class);
        UUID ownerMemberId = rows.getObject("owner_member_id", UUID.class);
        CartState state = state(rows.getString("state"));
        long version = rows.getObject("version", Long.class);
        List<CartItem> items = new ArrayList<>();
        do {
            UUID skuId = rows.getObject("sku_id", UUID.class);
            if (skuId != null) {
                items.add(new CartItem(skuId, rows.getObject("quantity", Long.class),
                        rows.getObject("line_version", Long.class)));
            }
        } while (rows.next());
        return Optional.of(new Cart(id, ownerMemberId, state, version, items));
    }

    private static CartState state(String value) {
        return switch (value) {
            case "ACTIVE" -> CartState.ACTIVE;
            case "CLAIMED" -> CartState.CLAIMED;
            case "EXPIRED" -> CartState.EXPIRED;
            default -> throw new IllegalStateException("Invalid stored cart state");
        };
    }
}
