package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.valueobject.EcCategoryLink;
import com.netakiryosuke.ec.domain.valueobject.EcImageLink;
import com.netakiryosuke.ec.domain.valueobject.EcProductStatus;
import com.netakiryosuke.ec.domain.valueobject.EcSkuState;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EcProductTest {
    private final UUID ecProductId = UUID.randomUUID();
    private final UUID masterProductId = UUID.randomUUID();
    private final UUID skuId = UUID.randomUUID();
    private static final Instant FROM = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant TO = FROM.plusSeconds(3600);

    @Test
    @DisplayName("掲載のローカル判定では開始を含み終了を除く。画像の保存位置を維持する")
    void evaluatesLocalPublication() {
        // Given
        EcImageLink second = new EcImageLink(UUID.randomUUID(), 2);
        EcImageLink first = new EcImageLink(UUID.randomUUID(), 0);
        EcProduct ecProduct = product(EcProductStatus.PUBLISHED, skuId, List.of(sku(ecProductId)),
                List.of(second, first));

        // When・Then
        Assertions.assertThat(ecProduct.locallyPublishedAt(FROM.minusNanos(1))).isFalse();
        Assertions.assertThat(ecProduct.locallyPublishedAt(FROM)).isTrue();
        Assertions.assertThat(ecProduct.locallyPublishedAt(TO)).isFalse();
        Assertions.assertThat(ecProduct.imageLinks()).containsExactly(first, second);
    }

    @Test
    @DisplayName("代表SKUなしのDRAFTは許容するが、別所属のSKUや重複する位置を拒否する")
    void validatesOwnershipAndRepresentative() {
        // Given
        EcImageLink image = new EcImageLink(UUID.randomUUID(), 0);
        EcImageLink duplicate = new EcImageLink(UUID.randomUUID(), 0);

        // When・Then
        Assertions.assertThat(product(EcProductStatus.DRAFT, null, List.of(), List.of())
                .locallyPublishedAt(FROM)).isFalse();
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                product(EcProductStatus.PUBLISHED, null, List.of(sku(ecProductId)), List.of()));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                product(EcProductStatus.PUBLISHED, skuId, List.of(sku(UUID.randomUUID())), List.of()));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                product(EcProductStatus.DRAFT, null, List.of(), List.of(image, duplicate)));
    }

    private EcSku sku(UUID parentId) {
        return new EcSku(parentId, skuId, EcSkuState.ACTIVE, true, true, true, List.of(), 0);
    }

    private EcProduct product(EcProductStatus status, UUID representativeSkuId, List<EcSku> skus,
            List<EcImageLink> imageLinks) {
        return new EcProduct(ecProductId, masterProductId, "商品", "説明", status, FROM, TO,
                representativeSkuId, skus, List.of(new EcCategoryLink(ecProductId, UUID.randomUUID())), imageLinks, 0);
    }
}
