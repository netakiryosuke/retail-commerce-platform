package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.valueobject.CartState;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CartTest {
    private static final long MAX = 9_007_199_254_740_991L;

    @Test
    @DisplayName("匿名・会員カートの新規IDはv7で初期状態と版が固定される")
    void createsCart() {
        // Given
        UUID anonymousId = id();
        UUID memberId = UUID.randomUUID();

        // When
        Cart anonymous = Cart.anonymous(anonymousId);
        Cart owned = Cart.owned(id(), memberId);

        // Then
        Assertions.assertThat(anonymous.id()).isEqualTo(anonymousId);
        Assertions.assertThat(anonymous.ownerMemberId()).isNull();
        Assertions.assertThat(anonymous.state()).isEqualTo(CartState.ACTIVE);
        Assertions.assertThat(anonymous.version()).isZero();
        Assertions.assertThat(anonymous.items()).isEmpty();
        Assertions.assertThat(owned.ownerMemberId()).isEqualTo(memberId);
        Assertions.assertThat(owned.state()).isEqualTo(CartState.ACTIVE);
        Assertions.assertThatThrownBy(() -> Cart.anonymous(UUID.randomUUID())).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> Cart.owned(id(), null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("同SKU加算・変更・除去で親版を進め、他明細は保持する")
    void editsItems() {
        // Given
        Cart initial = Cart.anonymous(id());
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        // When
        Cart one = initial.addItem(first, 2, 0);
        Cart two = one.addItem(second, 4, 1);
        Cart added = two.addItem(first, 3, 2);
        Cart updated = added.updateItem(first, 1, 3);
        Cart removed = updated.removeItem(first, 4);

        // Then
        Assertions.assertThat(added.findItem(first)).contains(new CartItem(first, 5, 2));
        Assertions.assertThat(updated.findItem(first)).contains(new CartItem(first, 1, 3));
        Assertions.assertThat(removed.findItem(first)).isEmpty();
        Assertions.assertThat(removed.items()).containsExactly(new CartItem(second, 4, 2));
        Assertions.assertThat(removed.version()).isEqualTo(5);
        Assertions.assertThat(initial.items()).isEmpty();
        Assertions.assertThat(two.version()).isEqualTo(2);
    }

    @Test
    @DisplayName("同じSKUと数量の削除・再追加でも旧Checkoutの明細版を再使用しない")
    void readdingItemUsesNewLineGeneration() {
        // Given
        UUID skuId = UUID.randomUUID();
        Cart original = Cart.anonymous(id()).addItem(skuId, 2, 0);
        CartItem checkoutItem = original.findItem(skuId).orElseThrow();

        // When
        Cart removed = original.removeItem(skuId, original.version());
        Cart readded = removed.addItem(skuId, checkoutItem.quantity(), removed.version());
        CartItem currentItem = readded.findItem(skuId).orElseThrow();

        // Then
        Assertions.assertThat(removed.findItem(skuId)).isEmpty();
        Assertions.assertThat(currentItem.skuId()).isEqualTo(checkoutItem.skuId());
        Assertions.assertThat(currentItem.quantity()).isEqualTo(checkoutItem.quantity());
        Assertions.assertThat(currentItem.lineVersion()).isGreaterThan(checkoutItem.lineVersion());
        Assertions.assertThat(currentItem.lineVersion()).isEqualTo(readded.version());
        Assertions.assertThat(original.findItem(skuId)).contains(checkoutItem);
    }

    @Test
    @DisplayName("古い親版・存在しない明細・期限切れの変更を拒否する")
    void rejectsInvalidEdit() {
        // Given
        UUID skuId = UUID.randomUUID();
        Cart current = Cart.anonymous(id()).addItem(skuId, 1, 0);
        Cart expired = new Cart(current.id(), null, CartState.EXPIRED, current.version(), current.items());

        // When・Then
        Assertions.assertThatThrownBy(() -> current.updateItem(skuId, 2, 0)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> current.removeItem(skuId, 0)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> current.addItem(skuId, 1, 0)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> current.updateItem(UUID.randomUUID(), 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> current.removeItem(UUID.randomUUID(), 1))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> expired.addItem(skuId, 1, 1)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> expired.updateItem(skuId, 1, 1)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> expired.removeItem(skuId, 1)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(current.items()).containsExactly(new CartItem(skuId, 1, 1));
    }

    @Test
    @DisplayName("匿名カートの所有者は一度だけ固定し、明細を保ったまま本人カートとして変更できる")
    void claimsOnce() {
        // Given
        UUID skuId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        Cart anonymous = Cart.anonymous(id()).addItem(skuId, 2, 0);

        // When
        Cart claimed = anonymous.claim(memberId);
        Cart edited = claimed.addItem(skuId, 1, 2);

        // Then
        Assertions.assertThat(claimed.id()).isEqualTo(anonymous.id());
        Assertions.assertThat(claimed.ownerMemberId()).isEqualTo(memberId);
        Assertions.assertThat(claimed.state()).isEqualTo(CartState.CLAIMED);
        Assertions.assertThat(claimed.version()).isEqualTo(2);
        Assertions.assertThat(claimed.items()).isEqualTo(anonymous.items());
        Assertions.assertThat(edited.findItem(skuId)).contains(new CartItem(skuId, 3, 2));
        Assertions.assertThatThrownBy(() -> claimed.claim(memberId)).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> claimed.claim(UUID.randomUUID())).isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> Cart.owned(id(), memberId).claim(UUID.randomUUID()))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> new Cart(id(), null, CartState.EXPIRED, 0, List.of()).claim(memberId))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("復元でも重複SKU・所有者なし引継ぎ済み・不正な版を拒否する")
    void validatesRehydration() {
        // Given
        UUID cartId = UUID.randomUUID();
        UUID skuId = UUID.randomUUID();
        CartItem item = new CartItem(skuId, 1, 0);

        // When・Then
        Assertions.assertThat(new Cart(cartId, null, CartState.ACTIVE, 0, List.of(item)).id()).isEqualTo(cartId);
        Assertions.assertThatThrownBy(() -> new Cart(cartId, null, CartState.ACTIVE, 0,
                List.of(new CartItem(skuId, 1, 1)))).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new Cart(cartId, null, CartState.ACTIVE, 0, List.of(item, item)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new Cart(cartId, null, CartState.CLAIMED, 0, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new Cart(cartId, null, null, 0, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new Cart(cartId, null, CartState.ACTIVE, -1, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new Cart(cartId, null, CartState.ACTIVE, MAX + 1, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new Cart(null, null, CartState.ACTIVE, 0, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new Cart(cartId, null, CartState.ACTIVE, 0, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("100種類の上限で同SKU加算はでき、新SKU追加と版範囲超過は拒否する")
    void validatesItemCountAndVersion() {
        // Given
        List<CartItem> items = IntStream.range(0, 100)
                .mapToObj(index -> new CartItem(new UUID(0, index), 1, 0)).toList();
        UUID cartId = id();
        Cart full = new Cart(cartId, null, CartState.ACTIVE, 0, items);
        Cart versionLimit = new Cart(cartId, null, CartState.ACTIVE, MAX, items);

        // When
        Cart added = full.addItem(items.getFirst().skuId(), 1, 0);

        // Then
        Assertions.assertThat(added.items()).hasSize(100);
        Assertions.assertThat(added.items().getFirst().quantity()).isEqualTo(2);
        Assertions.assertThatThrownBy(() -> full.addItem(UUID.randomUUID(), 1, 0))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> versionLimit.removeItem(items.getFirst().skuId(), MAX))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> versionLimit.claim(UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("復元元の可変明細一覧と参照先から集約を変更できない")
    void protectsItems() {
        // Given
        CartItem item = new CartItem(UUID.randomUUID(), 1, 0);
        List<CartItem> source = new ArrayList<>();
        source.add(item);

        // When
        Cart cart = new Cart(id(), null, CartState.ACTIVE, 0, source);
        source.clear();

        // Then
        Assertions.assertThat(cart.items()).containsExactly(item);
        Assertions.assertThatThrownBy(() -> cart.items().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("購入対象SKUの正規カート数量と明細版だけを固定し、元カートを変更しない")
    void selectsCheckoutItems() {
        // Given
        UUID firstSkuId = UUID.randomUUID();
        UUID secondSkuId = UUID.randomUUID();
        UUID thirdSkuId = UUID.randomUUID();
        Cart cart = Cart.owned(id(), UUID.randomUUID()).addItem(firstSkuId, 2, 0)
                .addItem(secondSkuId, 3, 1).addItem(thirdSkuId, 4, 2);

        // When
        List<CartItem> selected = cart.selectItemsForCheckout(List.of(thirdSkuId, firstSkuId));

        // Then
        Assertions.assertThat(selected).containsExactly(new CartItem(thirdSkuId, 4, 3),
                new CartItem(firstSkuId, 2, 1));
        Assertions.assertThat(cart.items()).containsExactly(new CartItem(firstSkuId, 2, 1),
                new CartItem(secondSkuId, 3, 2), new CartItem(thirdSkuId, 4, 3));
        Assertions.assertThat(cart.version()).isEqualTo(3);
        Assertions.assertThatThrownBy(selected::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("匿名カートは購入対象を確定せず、会員引継ぎ済みカートでは正規明細を選択できる")
    void requiresOwnedUnexpiredCartForCheckout() {
        // Given
        UUID skuId = UUID.randomUUID();
        Cart anonymous = Cart.anonymous(id()).addItem(skuId, 2, 0);
        Cart claimed = anonymous.claim(UUID.randomUUID());
        Cart expired = new Cart(claimed.id(), claimed.ownerMemberId(), CartState.EXPIRED,
                claimed.version(), claimed.items());

        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                anonymous.selectItemsForCheckout(List.of(skuId)));
        Assertions.assertThat(claimed.selectItemsForCheckout(List.of(skuId))).containsExactlyElementsOf(claimed.items());
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                expired.selectItemsForCheckout(List.of(skuId)));
    }

    @Test
    @DisplayName("カートにないSKU・重複・空・nullを含む選択は一部だけ返さず全体を拒否する")
    void rejectsInvalidCheckoutSelection() {
        // Given
        UUID skuId = UUID.randomUUID();
        Cart cart = Cart.owned(id(), UUID.randomUUID()).addItem(skuId, 1, 0);

        // When
        // Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                cart.selectItemsForCheckout(List.of(skuId, UUID.randomUUID())));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                cart.selectItemsForCheckout(List.of(skuId, skuId)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> cart.selectItemsForCheckout(List.of()));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> cart.selectItemsForCheckout(null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                cart.selectItemsForCheckout(Arrays.asList(skuId, null)));
        Assertions.assertThat(cart.items()).containsExactly(new CartItem(skuId, 1, 1));
    }

    @Test
    @DisplayName("購入対象SKUは100件まで全件を選択でき、101件を拒否する")
    void validatesCheckoutSelectionCount() {
        // Given
        List<CartItem> items = IntStream.range(0, 100)
                .mapToObj(index -> new CartItem(new UUID(0, index), 1, 0)).toList();
        Cart cart = new Cart(id(), UUID.randomUUID(), CartState.ACTIVE, 0, items);
        List<UUID> targetSkuIds = items.stream().map(CartItem::skuId).toList();
        List<UUID> tooMany = IntStream.range(0, 101).mapToObj(index -> new UUID(0, index)).toList();

        // When
        List<CartItem> selected = cart.selectItemsForCheckout(targetSkuIds);

        // Then
        Assertions.assertThat(selected).containsExactlyElementsOf(items);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> cart.selectItemsForCheckout(tooMany));
    }

    private static UUID id() {
        return new UUID(0x0195f8ab12347000L, UUID.randomUUID().getLeastSignificantBits());
    }
}
