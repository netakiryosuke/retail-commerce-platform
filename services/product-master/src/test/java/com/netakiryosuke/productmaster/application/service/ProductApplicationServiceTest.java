package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.Product;
import com.netakiryosuke.productmaster.domain.entity.Sku;
import com.netakiryosuke.productmaster.domain.repository.ProductRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPrice;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPriceType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class ProductApplicationServiceTest {
    private static final UUID PRODUCT_ID = UUID.fromString("0195f8ab-1234-7000-8000-000000000001");
    private static final UUID SKU_ID = UUID.fromString("0195f8ab-1234-7000-8000-000000000002");
    private static final UUID BRAND_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID CATEGORY_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID TAX_CLASSIFICATION_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final UUID OTHER_PRODUCT_ID = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final UUID OTHER_SKU_ID = UUID.fromString("55555555-5555-4555-8555-555555555555");
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");

    private final ProductRepository productRepository = Mockito.mock(ProductRepository.class);
    private final ProductApplicationService service = new ProductApplicationService(productRepository);

    @Test
    @DisplayName("商品照会は所属SKUと保持された色・サイズを変更せず返す")
    void looksUpProductAggregate() {
        // Given
        Product product = createProduct(PRODUCT_ID, SKU_ID);
        Mockito.when(productRepository.findById(PRODUCT_ID)).thenReturn(Optional.of(product));

        // When
        Product result = service.lookup(PRODUCT_ID);

        // Then
        Assertions.assertThat(result).isEqualTo(product);
        Assertions.assertThat(result.skus()).containsExactly(product.lookupSku(SKU_ID));
        Assertions.assertThat(result.lookupSku(SKU_ID).color()).isEqualTo("赤 ");
        Assertions.assertThat(result.lookupSku(SKU_ID).size()).isEqualTo("Ｓ");
        Mockito.verify(productRepository).findById(PRODUCT_ID);
        Mockito.verifyNoMoreInteractions(productRepository);
    }

    @Test
    @DisplayName("SKU照会は指定された親商品内のSKUだけを返す")
    void looksUpSkuWithinProduct() {
        // Given
        Product product = createProduct(PRODUCT_ID, SKU_ID);
        Mockito.when(productRepository.findById(PRODUCT_ID)).thenReturn(Optional.of(product));

        // When
        Sku result = service.lookupSku(PRODUCT_ID, SKU_ID);

        // Then
        Assertions.assertThat(result).isEqualTo(product.lookupSku(SKU_ID));
        Mockito.verify(productRepository).findById(PRODUCT_ID);
        Mockito.verifyNoMoreInteractions(productRepository);
    }

    @Test
    @DisplayName("不存在の商品照会は識別子を含まない固定の例外で失敗する")
    void rejectsMissingProduct() {
        // Given
        Mockito.when(productRepository.findById(PRODUCT_ID)).thenReturn(Optional.empty());

        // When・Then
        Assertions.assertThatThrownBy(() -> service.lookup(PRODUCT_ID))
                .isInstanceOf(ProductResourceNotFoundException.class)
                .hasMessage("Product resource not found");
        Mockito.verify(productRepository).findById(PRODUCT_ID);
        Mockito.verifyNoMoreInteractions(productRepository);
    }

    @Test
    @DisplayName("他の商品に存在するSKUも指定親に所属しなければ照会できない")
    void rejectsSkuFromDifferentProduct() {
        // Given
        Product product = createProduct(PRODUCT_ID, SKU_ID);
        Product otherProduct = createProduct(OTHER_PRODUCT_ID, OTHER_SKU_ID);
        Mockito.when(productRepository.findById(PRODUCT_ID)).thenReturn(Optional.of(product));

        // When・Then
        Assertions.assertThatThrownBy(() -> service.lookupSku(PRODUCT_ID, otherProduct.lookupSku(OTHER_SKU_ID).id()))
                .isInstanceOf(ProductResourceNotFoundException.class)
                .hasMessage("Product resource not found");
        Mockito.verify(productRepository).findById(PRODUCT_ID);
        Mockito.verifyNoMoreInteractions(productRepository);
    }

    @Test
    @DisplayName("親商品が不存在のSKU照会も同じ固定の例外で失敗する")
    void rejectsSkuWhenParentIsMissing() {
        // Given
        Mockito.when(productRepository.findById(PRODUCT_ID)).thenReturn(Optional.empty());

        // When・Then
        Assertions.assertThatThrownBy(() -> service.lookupSku(PRODUCT_ID, SKU_ID))
                .isInstanceOf(ProductResourceNotFoundException.class)
                .hasMessage("Product resource not found");
        Mockito.verify(productRepository).findById(PRODUCT_ID);
        Mockito.verifyNoMoreInteractions(productRepository);
    }

    @Test
    @DisplayName("廃止した商品・SKUも管理用照会では版を維持して取得できる")
    void looksUpRetiredProductAndSku() {
        // Given
        Product retired = createProduct(PRODUCT_ID, SKU_ID).retire(NOW);
        Mockito.when(productRepository.findById(PRODUCT_ID)).thenReturn(Optional.of(retired));

        // When
        Product product = service.lookup(PRODUCT_ID);
        Sku sku = service.lookupSku(PRODUCT_ID, SKU_ID);

        // Then
        Assertions.assertThat(product.status()).isEqualTo(MasterStatus.RETIRED);
        Assertions.assertThat(product.version()).isEqualTo(retired.version());
        Assertions.assertThat(sku.status()).isEqualTo(MasterStatus.RETIRED);
        Assertions.assertThat(sku.version()).isEqualTo(retired.lookupSku(SKU_ID).version());
        Mockito.verify(productRepository, Mockito.times(2)).findById(PRODUCT_ID);
        Mockito.verifyNoMoreInteractions(productRepository);
    }

    @Test
    @DisplayName("DB取得時の障害を不存在に変換しない")
    void preservesRepositoryFailure() {
        // Given
        IllegalStateException storageFailure = new IllegalStateException("Stored product aggregate is invalid");
        Mockito.when(productRepository.findById(PRODUCT_ID)).thenThrow(storageFailure);

        // When・Then
        Assertions.assertThatThrownBy(() -> service.lookupSku(PRODUCT_ID, SKU_ID)).isSameAs(storageFailure);
        Mockito.verify(productRepository).findById(PRODUCT_ID);
        Mockito.verifyNoMoreInteractions(productRepository);
    }

    private static Product createProduct(UUID productId, UUID skuId) {
        Sku sku = new Sku(skuId, productId, "SKU-1", null, "赤 ", "Ｓ",
                TAX_CLASSIFICATION_ID, new StandardPrice(1000, StandardPriceType.INCLUSIVE),
                true, true, MasterStatus.ACTIVE, 0, NOW);
        return new Product(productId, "P-1", "商品", BRAND_ID, CATEGORY_ID,
                MasterStatus.ACTIVE, 0, NOW, List.of(sku));
    }
}
