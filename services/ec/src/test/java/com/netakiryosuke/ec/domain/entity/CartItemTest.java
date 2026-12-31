package com.netakiryosuke.ec.domain.entity;

import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CartItemTest {
    private static final long MAX = 9_007_199_254_740_991L;

    @Test
    @DisplayName("数量の加算と指定数量への更新は同じSKUを保ち明細版を進める")
    void changesQuantity() {
        // Given
        UUID skuId = UUID.randomUUID();
        CartItem initial = new CartItem(skuId, 2, 0);

        // When
        CartItem added = initial.add(3);
        CartItem updated = added.updateQuantity(1);

        // Then
        Assertions.assertThat(added).isEqualTo(new CartItem(skuId, 5, 1));
        Assertions.assertThat(updated).isEqualTo(new CartItem(skuId, 1, 2));
        Assertions.assertThat(initial.quantity()).isEqualTo(2);
    }

    @Test
    @DisplayName("数量・明細版は安全整数の境界で検証される")
    void validatesBoundary() {
        // Given
        UUID skuId = UUID.randomUUID();

        // When・Then
        Assertions.assertThat(new CartItem(skuId, MAX, MAX).quantity()).isEqualTo(MAX);
        Assertions.assertThatThrownBy(() -> new CartItem(skuId, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new CartItem(skuId, -1, 0))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new CartItem(skuId, MAX + 1, 0))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new CartItem(skuId, 1, -1))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new CartItem(skuId, 1, MAX + 1))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new CartItem(null, 1, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("加算・更新時の範囲超過や非正数量を拒否し元明細を変更しない")
    void rejectsInvalidChanges() {
        // Given
        CartItem quantityLimit = new CartItem(UUID.randomUUID(), MAX, 0);
        CartItem versionLimit = new CartItem(UUID.randomUUID(), 1, MAX);

        // When・Then
        Assertions.assertThatThrownBy(() -> quantityLimit.add(1)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> quantityLimit.add(Long.MAX_VALUE)).isInstanceOf(ArithmeticException.class);
        Assertions.assertThatThrownBy(() -> quantityLimit.add(0)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> quantityLimit.add(-1)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> quantityLimit.updateQuantity(0)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> versionLimit.updateQuantity(2)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(quantityLimit.quantity()).isEqualTo(MAX);
        Assertions.assertThat(versionLimit.lineVersion()).isEqualTo(MAX);
    }
}
