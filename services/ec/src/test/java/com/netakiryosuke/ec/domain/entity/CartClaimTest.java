package com.netakiryosuke.ec.domain.entity;

import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CartClaimTest {
    @Test
    @DisplayName("引継ぎ済みカートの同一ID・固定所有者と確定時刻を保持する")
    void confirmsClaim() {
        // Given
        UUID cartId = id();
        UUID memberId = UUID.randomUUID();
        Cart claimed = Cart.anonymous(cartId).claim(memberId);
        UUID claimId = id();
        Instant time = Instant.parse("2027-01-01T00:00:00Z");

        // When
        CartClaim claim = CartClaim.confirmed(claimId, claimed, time);

        // Then
        Assertions.assertThat(claim).isEqualTo(new CartClaim(claimId, cartId, memberId, time));
    }

    @Test
    @DisplayName("未引継ぎカートや新規v7でない確定記録を拒否する")
    void rejectsInvalidConfirmation() {
        // Given
        Cart anonymous = Cart.anonymous(id());
        Cart claimed = anonymous.claim(UUID.randomUUID());

        // When・Then
        Assertions.assertThatThrownBy(() -> CartClaim.confirmed(id(), anonymous, Instant.EPOCH))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> CartClaim.confirmed(UUID.randomUUID(), claimed, Instant.EPOCH))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> CartClaim.confirmed(id(), claimed, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("保存済み記録の復元でも主体・参照・時刻を必須とする")
    void validatesRestoration() {
        // Given
        UUID claimId = UUID.randomUUID();
        UUID cartId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();

        // When・Then
        Assertions.assertThat(new CartClaim(claimId, cartId, memberId, Instant.EPOCH).id()).isEqualTo(claimId);
        Assertions.assertThatThrownBy(() -> new CartClaim(null, cartId, memberId, Instant.EPOCH))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new CartClaim(claimId, null, memberId, Instant.EPOCH))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new CartClaim(claimId, cartId, null, Instant.EPOCH))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new CartClaim(claimId, cartId, memberId, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static UUID id() {
        return new UUID(0x0195f8ab12347000L, UUID.randomUUID().getLeastSignificantBits());
    }
}
