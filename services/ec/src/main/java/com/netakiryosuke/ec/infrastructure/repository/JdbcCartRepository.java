package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.Cart;
import com.netakiryosuke.ec.domain.entity.CartItem;
import com.netakiryosuke.ec.domain.repository.CartRepository;
import com.netakiryosuke.ec.domain.valueobject.CartState;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class JdbcCartRepository implements CartRepository {
    private final JdbcClient jdbcClient;

    public JdbcCartRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public Optional<Cart> findById(UUID cartId) {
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

    @Override
    public Optional<Cart> findByIdForUpdate(UUID cartId) {
        requireWriteTransaction();
        Optional<UUID> lockedCartId = jdbcClient.sql("""
                        SELECT id
                        FROM ec.carts
                        WHERE id = :cartId
                        FOR UPDATE
                        """)
                .param("cartId", cartId)
                .query(UUID.class)
                .optional();
        return lockedCartId.flatMap(this::findById);
    }

    @Override
    public Cart save(Cart cart) {
        requireWriteTransaction();
        Optional<Cart> stored = findByIdForUpdate(cart.id());
        if (stored.isEmpty()) {
            return insertOwned(cart);
        }
        Cart previous = stored.orElseThrow();
        if (Math.incrementExact(previous.version()) != cart.version()) {
            throw new OptimisticLockingFailureException("Cart version conflicts");
        }
        boolean updated;
        if (previous.state() == CartState.ACTIVE && previous.ownerMemberId() == null
                && cart.state() == CartState.CLAIMED && cart.ownerMemberId() != null) {
            updated = updateClaimed(previous, cart);
        } else {
            updated = updateItems(previous, cart);
        }
        if (!updated) {
            throw new OptimisticLockingFailureException("Cart update conflicts");
        }
        return cart;
    }

    private Cart insertOwned(Cart cart) {
        if (!cart.equals(Cart.owned(cart.id(), cart.ownerMemberId()))) {
            throw new IllegalArgumentException("Expected a new owned cart");
        }
        int inserted = jdbcClient.sql("""
                        INSERT INTO ec.carts (id, owner_member_id, version, created_at, updated_at, state)
                        VALUES (:cartId, :memberId, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'ACTIVE')
                        """)
                .param("cartId", cart.id())
                .param("memberId", cart.ownerMemberId())
                .update();
        requireSingleRow(inserted);
        return cart;
    }

    private boolean updateItems(Cart previous, Cart changed) {
        requireWriteTransaction();
        if (!previous.id().equals(changed.id())
                || !Objects.equals(previous.ownerMemberId(), changed.ownerMemberId())
                || previous.state() != changed.state()
                || previous.state() == CartState.EXPIRED
                || Math.incrementExact(previous.version()) != changed.version()) {
            throw new OptimisticLockingFailureException("Invalid cart item transition");
        }
        int updated = jdbcClient.sql("""
                        UPDATE ec.carts
                        SET version = :version, updated_at = CURRENT_TIMESTAMP
                        WHERE id = :cartId AND version = :expectedVersion AND state = :state
                          AND owner_member_id IS NOT DISTINCT FROM CAST(:memberId AS UUID)
                        """)
                .param("version", changed.version())
                .param("cartId", previous.id())
                .param("expectedVersion", previous.version())
                .param("state", previous.state().name())
                .param("memberId", previous.ownerMemberId())
                .update();
        if (updated == 0) {
            return false;
        }
        for (CartItem item : previous.items()) {
            if (changed.findItem(item.skuId()).isEmpty()) {
                int deleted = jdbcClient.sql("""
                                DELETE FROM ec.cart_items
                                WHERE cart_id = :cartId AND sku_id = :skuId
                                """)
                        .param("cartId", changed.id())
                        .param("skuId", item.skuId())
                        .update();
                requireSingleRow(deleted);
            }
        }
        for (CartItem item : changed.items()) {
            if (previous.findItem(item.skuId()).filter(item::equals).isEmpty()) {
                int saved = jdbcClient.sql("""
                                INSERT INTO ec.cart_items (cart_id, sku_id, quantity, line_version)
                                VALUES (:cartId, :skuId, :quantity, :lineVersion)
                                ON CONFLICT (cart_id, sku_id) DO UPDATE
                                SET quantity = EXCLUDED.quantity, line_version = EXCLUDED.line_version
                                """)
                        .param("cartId", changed.id())
                        .param("skuId", item.skuId())
                        .param("quantity", item.quantity())
                        .param("lineVersion", item.lineVersion())
                        .update();
                requireSingleRow(saved);
            }
        }
        return true;
    }

    private boolean updateClaimed(Cart previous, Cart claimed) {
        requireWriteTransaction();
        if (!previous.claim(claimed.ownerMemberId()).equals(claimed)) {
            throw new IllegalArgumentException("Invalid claimed cart transition");
        }
        return jdbcClient.sql("""
                        UPDATE ec.carts
                        SET owner_member_id = :memberId, state = 'CLAIMED',
                            capability_hash = NULL, capability_key_version = NULL,
                            version = :version, updated_at = CURRENT_TIMESTAMP
                        WHERE id = :cartId AND version = :expectedVersion
                          AND state = 'ACTIVE' AND owner_member_id IS NULL
                          AND capability_hash IS NOT NULL AND capability_key_version IS NOT NULL
                        """)
                .param("memberId", claimed.ownerMemberId())
                .param("version", claimed.version())
                .param("cartId", previous.id())
                .param("expectedVersion", previous.version())
                .update() == 1;
    }

    private static void requireSingleRow(int count) {
        if (count != 1) {
            throw new IllegalStateException("Expected one cart row to change");
        }
    }

    private static void requireWriteTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Cart lock or write requires a write transaction");
        }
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
