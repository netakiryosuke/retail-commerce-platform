package com.netakiryosuke.ec.domain.valueobject;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EcCategoryLinkTest {
    private final UUID ecProductId = UUID.randomUUID();
    private final UUID ecCategoryId = UUID.randomUUID();

    @Test
    @DisplayName("EC商品とEC独自カテゴリの組を保持する")
    void retainsEcProductAndCategory() {
        // Given
        // When
        EcCategoryLink link = new EcCategoryLink(ecProductId, ecCategoryId);

        // Then
        Assertions.assertThat(link.ecProductId()).isEqualTo(ecProductId);
        Assertions.assertThat(link.ecCategoryId()).isEqualTo(ecCategoryId);
    }

    @Test
    @DisplayName("同一商品・カテゴリの組だけが同値となり多対多の別の組を区別する")
    void distinguishesManyToManyPairs() {
        // Given
        EcCategoryLink link = new EcCategoryLink(ecProductId, ecCategoryId);
        EcCategoryLink anotherCategory = new EcCategoryLink(ecProductId, UUID.randomUUID());
        EcCategoryLink anotherProduct = new EcCategoryLink(UUID.randomUUID(), ecCategoryId);

        // When
        HashSet<EcCategoryLink> links = new HashSet<>(
                List.of(link, new EcCategoryLink(ecProductId, ecCategoryId), anotherCategory, anotherProduct));

        // Then
        Assertions.assertThat(links).containsExactlyInAnyOrder(link, anotherCategory, anotherProduct);
    }

    @Test
    @DisplayName("異なる識別体系に同じUUID値が存在しても拒否しない")
    void acceptsSameUuidAcrossNamespaces() {
        // Given
        // When
        EcCategoryLink link = new EcCategoryLink(ecProductId, ecProductId);

        // Then
        Assertions.assertThat(link.ecCategoryId()).isEqualTo(ecProductId);
    }

    @Test
    @DisplayName("EC商品IDまたはECカテゴリID欠損を生成時に拒否する")
    void rejectsMissingIdentifiers() {
        // Given
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new EcCategoryLink(null, ecCategoryId));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new EcCategoryLink(ecProductId, null));
    }
}
