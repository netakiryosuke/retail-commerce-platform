package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import com.netakiryosuke.ec.domain.valueobject.CartState;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public record Cart(
        @NotNull
        UUID id,
        UUID ownerMemberId,
        @NotNull
        CartState state,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long version,
        @NotNull
        @Size(max = 100)
        List<@NotNull @Valid CartItem> items
) {
    public Cart(UUID id, UUID ownerMemberId, CartState state, long version, List<CartItem> items) {
        this.id = id;
        this.ownerMemberId = ownerMemberId;
        this.state = state;
        this.version = version;
        this.items = items == null ? null : Collections.unmodifiableList(new ArrayList<>(items));
        DomainValidator.validate(this);
        if (state == CartState.CLAIMED && ownerMemberId == null) {
            throw new IllegalArgumentException("Claimed cart requires an owner");
        }
        Set<UUID> skuIds = new HashSet<>();
        for (CartItem item : this.items) {
            if (item.lineVersion() > version) {
                throw new IllegalArgumentException("Cart line version exceeds cart version");
            }
            if (!skuIds.add(item.skuId())) {
                throw new IllegalArgumentException("Cart contains duplicate SKU");
            }
        }
    }

    public static Cart anonymous(UUID id) {
        requireNewId(id);
        return new Cart(id, null, CartState.ACTIVE, 0, List.of());
    }

    public static Cart owned(UUID id, UUID memberId) {
        requireNewId(id);
        if (memberId == null) {
            throw new IllegalArgumentException("Owned cart requires a member");
        }
        return new Cart(id, memberId, CartState.ACTIVE, 0, List.of());
    }

    public Optional<CartItem> findItem(UUID skuId) {
        return items.stream().filter(item -> item.skuId().equals(skuId)).findFirst();
    }

    public List<CartItem> selectItemsForCheckout(List<UUID> targetSkuIds) {
        if (ownerMemberId == null || state == CartState.EXPIRED) {
            throw new IllegalStateException("Checkout requires an active owned cart");
        }
        if (targetSkuIds == null || targetSkuIds.isEmpty() || targetSkuIds.size() > 100) {
            throw new IllegalArgumentException("Invalid checkout SKU count");
        }
        Set<UUID> selectedSkuIds = new HashSet<>();
        List<CartItem> selectedItems = new ArrayList<>();
        for (UUID skuId : targetSkuIds) {
            if (skuId == null || !selectedSkuIds.add(skuId)) {
                throw new IllegalArgumentException("Invalid or duplicate checkout SKU");
            }
            selectedItems.add(findItem(skuId).orElseThrow(() -> new IllegalArgumentException("Cart item not found")));
        }
        return List.copyOf(selectedItems);
    }

    public Cart addItem(UUID skuId, long quantity, long expectedCartVersion) {
        requireEditable(expectedCartVersion);
        Optional<CartItem> existing = findItem(skuId);
        if (existing.isPresent()) {
            return replaceItem(existing.orElseThrow().add(quantity));
        }
        List<CartItem> changed = new ArrayList<>(items);
        changed.add(new CartItem(skuId, quantity, Math.incrementExact(version)));
        return changed(changed);
    }

    public Cart updateItem(UUID skuId, long quantity, long expectedCartVersion) {
        requireEditable(expectedCartVersion);
        CartItem item = findItem(skuId).orElseThrow(() -> new IllegalArgumentException("Cart item not found"));
        return replaceItem(item.updateQuantity(quantity));
    }

    public Cart removeItem(UUID skuId, long expectedCartVersion) {
        requireEditable(expectedCartVersion);
        CartItem item = findItem(skuId).orElseThrow(() -> new IllegalArgumentException("Cart item not found"));
        List<CartItem> changed = new ArrayList<>(items);
        changed.remove(item);
        return changed(changed);
    }

    public Cart claim(UUID memberId) {
        if (state != CartState.ACTIVE || ownerMemberId != null || memberId == null) {
            throw new IllegalStateException("Cart cannot be claimed");
        }
        return new Cart(id, memberId, CartState.CLAIMED, Math.incrementExact(version), items);
    }

    private Cart replaceItem(CartItem replacement) {
        List<CartItem> changed = items.stream()
                .map(item -> item.skuId().equals(replacement.skuId()) ? replacement : item)
                .toList();
        return changed(changed);
    }

    private Cart changed(List<CartItem> changedItems) {
        return new Cart(id, ownerMemberId, state, Math.incrementExact(version), changedItems);
    }

    private void requireEditable(long expectedCartVersion) {
        if (state == CartState.EXPIRED) {
            throw new IllegalStateException("Cart is expired");
        }
        if (version != expectedCartVersion) {
            throw new IllegalStateException("Cart version conflicts");
        }
    }

    private static void requireNewId(UUID id) {
        if (id == null || id.version() != 7 || id.variant() != 2) {
            throw new IllegalArgumentException("Invalid generated cart identifier");
        }
    }

    @Override
    public String toString() {
        return "Cart[redacted]";
    }
}
