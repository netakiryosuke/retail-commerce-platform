package com.netakiryosuke.productmaster.domain.entity;

import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPrice;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPriceType;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProductTest {
    private static final UUID PRODUCT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID BRAND_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID CATEGORY_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final UUID TAX_CLASSIFICATION_ID = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final StandardPrice STANDARD_PRICE = new StandardPrice(1000, StandardPriceType.INCLUSIVE);

    @Test
    @DisplayName("商品は生成時のSKU集合を保持し、外部から変更できない")
    void immutableAggregate() {
        // Given
        List<Sku> initialSkus = new ArrayList<>(List.of(sku("SKU-1", null, null, null)));

        // When
        Product product = product(initialSkus);
        initialSkus.clear();

        // Then
        Assertions.assertThat(product.skus()).hasSize(1);
        Assertions.assertThatThrownBy(() -> product.skus().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("所属違いとSKUコード・JAN・色サイズ組の重複を拒否する")
    void rejectsInvalidSkuMembershipAndDuplicates() {
        // Given
        Sku initial = sku("SKU-1", "01234565", "青", null);
        Product product = product(List.of(initial));
        Sku foreign = new Sku(UUID.randomUUID(), UUID.randomUUID(), "SKU-2", null,
                "赤", null, TAX_CLASSIFICATION_ID, STANDARD_PRICE, true, true, MasterStatus.ACTIVE, 0, NOW);
        Product noVariation = product(List.of(sku("SKU-1", null, null, null)));

        // When・Then
        Assertions.assertThatThrownBy(() -> product.addSku(foreign, NOW)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> product.addSku(sku("SKU-1", null, "赤", null), NOW))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> product.addSku(sku("SKU-2", "01234565", "赤", null), NOW))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> product.addSku(sku("SKU-2", null, "青", null), NOW))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> noVariation.addSku(sku("SKU-2", null, null, null), NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("色・サイズは完全一致で比較し、空白・Unicode表現・大文字小文字・全半角の違いを保持する")
    void preservesDistinctVariationValues() {
        // Given
        List<String> variationValues = List.of("赤", "赤 ", "é", "e\u0301", "S", "s", "Ｓ");
        List<Sku> colorVariations = IntStream.range(0, variationValues.size())
                .mapToObj(index -> sku("COLOR-" + index, null, variationValues.get(index), "固定")).toList();
        List<Sku> sizeVariations = IntStream.range(0, variationValues.size())
                .mapToObj(index -> sku("SIZE-" + index, null, "固定", variationValues.get(index))).toList();

        // When・Then
        Assertions.assertThat(product(colorVariations).skus()).extracting(Sku::color)
                .containsExactlyElementsOf(variationValues);
        Assertions.assertThat(product(sizeVariations).skus()).extracting(Sku::size)
                .containsExactlyElementsOf(variationValues);
    }

    @Test
    @DisplayName("色・サイズの完全一致とnull同士の組の重複を生成時・追加時に拒否する")
    void rejectsExactVariationDuplicates() {
        // Given
        Sku initial = sku("SKU-1", null, "赤 ", "Ｓ");
        Sku duplicate = sku("SKU-2", null, "赤 ", "Ｓ");
        Sku unspecified = sku("SKU-3", null, null, null);
        Sku duplicateUnspecified = sku("SKU-4", null, null, null);

        // When・Then
        Assertions.assertThatThrownBy(() -> product(List.of(initial, duplicate)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> product(List.of(initial)).addSku(duplicate, NOW))
                .isInstanceOf(IllegalArgumentException.class);

        Assertions.assertThat(unspecified.color()).isNull();
        Assertions.assertThat(unspecified.size()).isNull();
        Assertions.assertThatThrownBy(() -> product(List.of(unspecified, duplicateUnspecified)))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> product(List.of(unspecified)).addSku(duplicateUnspecified, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("SKU更新時も色・サイズの入力値を保持し、完全一致の重複だけを拒否する")
    void updatesVariationWithoutNormalization() {
        // Given
        Sku firstSku = sku("SKU-1", null, "赤", "S");
        Sku secondSku = sku("SKU-2", null, "青", "M");
        Product initial = product(List.of(firstSku, secondSku));
        Sku candidate = new Sku(secondSku.id(), PRODUCT_ID, secondSku.code(), null, "赤 ", "S",
                TAX_CLASSIFICATION_ID, STANDARD_PRICE, true, true, MasterStatus.ACTIVE, 0, NOW);
        Sku duplicate = new Sku(secondSku.id(), PRODUCT_ID, secondSku.code(), null, "赤", "S",
                TAX_CLASSIFICATION_ID, STANDARD_PRICE, true, true, MasterStatus.ACTIVE, 1, NOW);

        // When・Then
        Product updated = initial.updateSku(candidate, NOW);
        Assertions.assertThat(updated.lookupSku(secondSku.id()).color()).isEqualTo("赤 ");
        Assertions.assertThat(updated.lookupSku(secondSku.id()).size()).isEqualTo("S");

        Assertions.assertThatThrownBy(() -> updated.updateSku(duplicate, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("任意の色・サイズではnullを許容し、空文字は拒否する")
    void acceptsNullButRejectsEmptyVariationValues() {
        // Given
        Sku unspecified = sku("SKU-1", null, null, null);

        // When・Then
        Assertions.assertThat(unspecified.color()).isNull();
        Assertions.assertThat(unspecified.size()).isNull();
        Assertions.assertThatThrownBy(() -> sku("SKU-1", null, "", null))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> sku("SKU-1", null, null, ""))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("SKU追加・更新・廃止は親版も更新し、最後の有効SKUを廃止できない")
    void enforcesAggregateVersionAndRetirement() {
        // Given
        Sku firstSku = sku("SKU-1", null, "赤", null);
        Product product = product(List.of(firstSku));

        // When・Then
        Assertions.assertThatThrownBy(() -> product.retireSku(firstSku.id(), NOW))
                .isInstanceOf(IllegalStateException.class);
        Sku secondSku = sku("SKU-2", null, "青", null);
        Product added = product.addSku(secondSku, NOW);
        Sku replacement = new Sku(firstSku.id(), PRODUCT_ID, firstSku.code(), null, "緑", null,
                TAX_CLASSIFICATION_ID, STANDARD_PRICE, false, false, MasterStatus.ACTIVE, firstSku.version(), NOW);
        Product changed = added.updateSku(replacement, NOW);
        Assertions.assertThat(changed.version()).isEqualTo(2);
        Assertions.assertThat(changed.lookupSku(firstSku.id()).version()).isEqualTo(1);
        Assertions.assertThat(changed.lookupSku(firstSku.id()).pointRedeemAllowed()).isFalse();
        Product retiredChild = changed.retireSku(firstSku.id(), NOW);
        Assertions.assertThat(retiredChild.version()).isEqualTo(3);
        Assertions.assertThat(retiredChild.lookupSku(firstSku.id()).version()).isEqualTo(2);
        Assertions.assertThat(retiredChild.retireSku(firstSku.id(), NOW)).isSameAs(retiredChild);
        Assertions.assertThatThrownBy(() -> retiredChild.updateSku(replacement, NOW))
                .isInstanceOf(IllegalStateException.class);
        Product retired = retiredChild.retire(NOW);
        Assertions.assertThat(retired.status()).isEqualTo(MasterStatus.RETIRED);
        Assertions.assertThat(retired.skus()).allMatch(sku -> sku.status() == MasterStatus.RETIRED);
        Assertions.assertThat(retired.retire(NOW)).isSameAs(retired);
        Assertions.assertThatThrownBy(() -> retired.addSku(sku("SKU-3", null, "白", null), NOW))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("復元時も稼働状態、最少SKU件数、必須項目を検証する")
    void validatesRehydration() {
        // Given
        Sku firstSku = sku("SKU-1", null, null, null);

        // When・Then
        Assertions.assertThatThrownBy(() -> product(List.of())).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> product(List.of(firstSku.retire(NOW))))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new Product(PRODUCT_ID, "P", "商品", BRAND_ID, CATEGORY_ID,
                MasterStatus.RETIRED, 0, NOW, List.of(firstSku))).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new Product(PRODUCT_ID, "P", "", BRAND_ID, CATEGORY_ID,
                MasterStatus.ACTIVE, 0, NOW, List.of(firstSku))).isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("廃止SKUを含む商品内SKU件数の上限を検証する")
    void validatesSkuCount() {
        // Given
        List<Sku> skus = IntStream.range(0, 100)
                .mapToObj(index -> sku("SKU-" + index, null, "色-" + index, null)).toList();
        Product product = product(skus);

        // When・Then
        Product retiredChild = product.retireSku(skus.getFirst().id(), NOW);
        Assertions.assertThat(retiredChild.skus()).hasSize(100);
        Assertions.assertThatThrownBy(() -> retiredChild.addSku(sku("SKU-101", null, "新色", null), NOW))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("JANは先頭ゼロを保持し、8桁・13桁のチェックディジットを確認する")
    void validatesJan() {
        // Given
        String jan8 = "01234565";
        String jan13 = "4006381333931";

        // When・Then
        Assertions.assertThat(sku("SKU-1", jan8, null, null).jan()).isEqualTo(jan8);
        Assertions.assertThat(sku("SKU-2", jan13, null, null).jan()).isEqualTo(jan13);
        Assertions.assertThatThrownBy(() -> sku("SKU-1", "01234566", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> sku("SKU-1", "0123456", null, null))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> sku("SKU-1", "０１２３４５６５", null, null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("商品名とSKU属性はUnicodeコードポイント長を適用し、不正なUnicodeを拒否する")
    void validatesUnicode() {
        // Given
        String supplementary = "🛍";
        String combining = "e\u0301".repeat(32);
        Sku firstSku = sku(supplementary.repeat(64), null, supplementary.repeat(64), null);

        // When・Then
        Product product = new Product(PRODUCT_ID, "P", supplementary.repeat(200), BRAND_ID, CATEGORY_ID,
                MasterStatus.ACTIVE, 0, NOW, List.of(firstSku));
        Assertions.assertThat(product.name()).isEqualTo(supplementary.repeat(200));
        Assertions.assertThatThrownBy(() -> product.update(supplementary.repeat(201), BRAND_ID, CATEGORY_ID, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThat(sku("SKU-1", null, combining, null).color()).isEqualTo(combining);
        Assertions.assertThatThrownBy(() -> sku("SKU-1", null, combining + "e", null))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> sku("SKU-1", null, "", null))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> sku("SKU-1", null, "\uD800", null))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> sku("SKU-1", null, "\uDC00", null))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> sku("SKU-1", null, "\0", null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("価格は整数円の境界と税区分、ポイント契約上の可否は明示値を検証する")
    void validatesPriceAndPointContract() {
        // Given
        long maximum = 9007199254740991L;

        // When・Then
        Assertions.assertThat(new StandardPrice(0, StandardPriceType.EXCLUSIVE).yen()).isZero();
        Assertions.assertThat(new StandardPrice(maximum, StandardPriceType.INCLUSIVE).yen())
                .isEqualTo(maximum);
        Assertions.assertThatThrownBy(() -> new StandardPrice(-1, StandardPriceType.INCLUSIVE))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new StandardPrice(maximum + 1, StandardPriceType.INCLUSIVE))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new StandardPrice(0, null)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Sku(UUID.randomUUID(), PRODUCT_ID, "SKU-1", null, null, null,
                TAX_CLASSIFICATION_ID, STANDARD_PRICE, null, true, MasterStatus.ACTIVE, 0, NOW))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("SKU更新時にID・所属商品ID・業務コードを変更できない")
    void rejectsSkuIdentityChanges() {
        // Given
        Sku sku = sku("SKU-1", null, null, null);
        Product product = product(List.of(sku));
        Sku changedId = new Sku(UUID.randomUUID(), PRODUCT_ID, sku.code(), null, null, null,
                TAX_CLASSIFICATION_ID, STANDARD_PRICE, true, true, MasterStatus.ACTIVE, 0, NOW);
        Sku changedProductId = new Sku(sku.id(), UUID.randomUUID(), sku.code(), null, null, null,
                TAX_CLASSIFICATION_ID, STANDARD_PRICE, true, true, MasterStatus.ACTIVE, 0, NOW);
        Sku changedCode = new Sku(sku.id(), PRODUCT_ID, "OTHER-CODE", null, null, null,
                TAX_CLASSIFICATION_ID, STANDARD_PRICE, true, true, MasterStatus.ACTIVE, 0, NOW);

        // When・Then
        Assertions.assertThatThrownBy(() -> product.updateSku(changedId, NOW)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> product.updateSku(changedProductId, NOW)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> product.updateSku(changedCode, NOW)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(product.skus()).containsExactly(sku);
        Assertions.assertThat(product.version()).isZero();
    }

    @Test
    @DisplayName("既存UUIDv4と新規UUIDv7を正本IDとして復元し、商品・SKU更新後も保持する")
    void preservesCanonicalIdentifiers() {
        // Given
        UUID newSkuId = UUID.fromString("0195f8ab-1234-7000-8000-000000000001");
        Sku existingSku = new Sku(newSkuId, PRODUCT_ID, "SKU-1", null, "赤", null,
                TAX_CLASSIFICATION_ID, STANDARD_PRICE, true, true, MasterStatus.ACTIVE, 0, NOW);
        Product restored = product(List.of(existingSku));

        Sku candidate = new Sku(newSkuId, PRODUCT_ID, existingSku.code(), null, "青", null,
                TAX_CLASSIFICATION_ID, STANDARD_PRICE, true, true, MasterStatus.ACTIVE, 0, NOW);

        // When
        Product updated = restored.updateSku(candidate, NOW).update("商品名更新", BRAND_ID, CATEGORY_ID, NOW);

        // Then
        Assertions.assertThat(updated.id()).isEqualTo(PRODUCT_ID);
        Assertions.assertThat(updated.lookupSku(newSkuId).id()).isEqualTo(newSkuId);
        Assertions.assertThat(updated.lookupSku(newSkuId).productId()).isEqualTo(PRODUCT_ID);
        Assertions.assertThat(updated.lookupSku(newSkuId).taxClassificationId()).isEqualTo(TAX_CLASSIFICATION_ID);
    }

    @Test
    @DisplayName("商品とSKUの版は0以上でなければならない")
    void validatesVersions() {
        // Given
        Sku sku = sku("SKU-1", null, null, null);
        Product initial = product(List.of(sku));

        // When・Then
        Assertions.assertThat(initial.version()).isZero();
        Assertions.assertThat(sku.version()).isZero();
        Product restored = new Product(PRODUCT_ID, "P", "商品", BRAND_ID, CATEGORY_ID,
                MasterStatus.ACTIVE, 1, NOW, List.of(sku));
        Assertions.assertThat(restored.version()).isEqualTo(1);
        Sku restoredSku = new Sku(sku.id(), PRODUCT_ID, sku.code(), null, null, null,
                TAX_CLASSIFICATION_ID, STANDARD_PRICE, true, true, MasterStatus.ACTIVE, 1, NOW);
        Assertions.assertThat(restoredSku.version()).isEqualTo(1);
        Assertions.assertThatThrownBy(() -> new Product(PRODUCT_ID, "P", "商品", BRAND_ID, CATEGORY_ID,
                MasterStatus.ACTIVE, -1, NOW, List.of(sku))).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Sku(sku.id(), PRODUCT_ID, sku.code(), null, null, null,
                TAX_CLASSIFICATION_ID, STANDARD_PRICE, true, true, MasterStatus.ACTIVE, -1, NOW))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("商品・SKUの必須IDとSKU集合のnullを生成時に拒否する")
    void rejectsNullRequiredIdsAndSkus() {
        // Given
        Sku sku = sku("SKU-1", null, null, null);
        List<Sku> skusWithNull = new ArrayList<>(List.of(sku));
        skusWithNull.add(null);

        // When・Then
        Assertions.assertThatThrownBy(() -> product(skusWithNull)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> product(null)).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Product(null, "P", "商品", BRAND_ID, CATEGORY_ID,
                MasterStatus.ACTIVE, 0, NOW, List.of(sku))).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Product(PRODUCT_ID, "P", "商品", null, CATEGORY_ID,
                MasterStatus.ACTIVE, 0, NOW, List.of(sku))).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Product(PRODUCT_ID, "P", "商品", BRAND_ID, null,
                MasterStatus.ACTIVE, 0, NOW, List.of(sku))).isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Sku(null, PRODUCT_ID, sku.code(), null, null, null,
                TAX_CLASSIFICATION_ID, STANDARD_PRICE, true, true, MasterStatus.ACTIVE, 0, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Sku(sku.id(), null, sku.code(), null, null, null,
                TAX_CLASSIFICATION_ID, STANDARD_PRICE, true, true, MasterStatus.ACTIVE, 0, NOW))
                .isInstanceOf(ConstraintViolationException.class);
        Assertions.assertThatThrownBy(() -> new Sku(sku.id(), PRODUCT_ID, sku.code(), null, null, null,
                null, STANDARD_PRICE, true, true, MasterStatus.ACTIVE, 0, NOW))
                .isInstanceOf(ConstraintViolationException.class);
    }

    private static Product product(List<Sku> skus) {
        return new Product(PRODUCT_ID, "P", "商品", BRAND_ID, CATEGORY_ID, MasterStatus.ACTIVE, 0, NOW, skus);
    }

    private static Sku sku(String code, String jan, String color, String size) {
        return new Sku(UUID.randomUUID(), PRODUCT_ID, code, jan, color, size, TAX_CLASSIFICATION_ID,
                STANDARD_PRICE, true, true, MasterStatus.ACTIVE, 0, NOW);
    }
}
