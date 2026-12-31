package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.Brand;
import com.netakiryosuke.productmaster.domain.entity.Product;
import com.netakiryosuke.productmaster.domain.entity.ProductCategory;
import com.netakiryosuke.productmaster.domain.entity.Sku;
import com.netakiryosuke.productmaster.domain.entity.TaxClassification;
import com.netakiryosuke.productmaster.domain.repository.BrandRepository;
import com.netakiryosuke.productmaster.domain.repository.ProductCategoryRepository;
import com.netakiryosuke.productmaster.domain.repository.ProductRepository;
import com.netakiryosuke.productmaster.domain.repository.TaxClassificationRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPrice;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPriceType;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

class ProductApplicationServiceTest {
    private static final UUID PRODUCT_ID = UUID.fromString("0195f8ab-1234-7000-8000-000000000001");
    private static final UUID SKU_ID = UUID.fromString("0195f8ab-1234-7000-8000-000000000002");
    private static final UUID BRAND_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID CATEGORY_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID TAX_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private final ProductRepository productRepository = Mockito.mock(ProductRepository.class);
    private final BrandRepository brandRepository = Mockito.mock(BrandRepository.class);
    private final ProductCategoryRepository categoryRepository = Mockito.mock(ProductCategoryRepository.class);
    private final TaxClassificationRepository taxRepository = Mockito.mock(TaxClassificationRepository.class);
    private final ProductApplicationService service = new ProductApplicationService(productRepository,
            brandRepository, categoryRepository, taxRepository, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    @DisplayName("新規採番済み商品・SKUを参照ロック検証後に登録し、既存参照UUIDを保持する")
    void registersAfterLockingReferences() {
        Product candidate = product(PRODUCT_ID, SKU_ID);
        Mockito.when(brandRepository.findByIdForUpdate(BRAND_ID))
                .thenReturn(Optional.of(new Brand(BRAND_ID, "B", "ブランド", MasterStatus.ACTIVE, 1, NOW)));
        Mockito.when(categoryRepository.findByIdForUpdate(CATEGORY_ID))
                .thenReturn(Optional.of(new ProductCategory(CATEGORY_ID, "C", "分類", null, MasterStatus.ACTIVE, 1, NOW)));
        Mockito.when(taxRepository.findByIdForUpdate(TAX_ID))
                .thenReturn(Optional.of(new TaxClassification(TAX_ID, "T", "税分類", MasterStatus.ACTIVE, 1, NOW)));

        Product registered = service.register(candidate);

        InOrder order = Mockito.inOrder(brandRepository, categoryRepository, taxRepository, productRepository);
        order.verify(brandRepository).findByIdForUpdate(BRAND_ID);
        order.verify(categoryRepository).findByIdForUpdate(CATEGORY_ID);
        order.verify(taxRepository).findByIdForUpdate(TAX_ID);
        order.verify(productRepository).insert(registered);
        Assertions.assertThat(registered.id()).isEqualTo(candidate.id());
        Assertions.assertThat(registered.lookupSku(SKU_ID).taxClassificationId()).isEqualTo(TAX_ID);
    }

    @Test
    @DisplayName("廃止ブランドを参照する新規登録を保存前に拒否する")
    void rejectsInactiveBrand() {
        Mockito.when(brandRepository.findByIdForUpdate(BRAND_ID))
                .thenReturn(Optional.of(new Brand(BRAND_ID, "B", "ブランド", MasterStatus.RETIRED, 1, NOW)));

        Assertions.assertThatThrownBy(() -> service.register(product(PRODUCT_ID, SKU_ID)))
                .isInstanceOf(IllegalStateException.class);
        Mockito.verifyNoInteractions(productRepository, categoryRepository, taxRepository);
    }

    @Test
    @DisplayName("SKU更新はSKU自身の版を検証し、既存v4のIDを再採番しない")
    void retainsExistingIdentifiersOnSkuUpdate() {
        UUID existingProductId = UUID.fromString("44444444-4444-4444-8444-444444444444");
        UUID existingSkuId = UUID.fromString("55555555-5555-4555-8555-555555555555");
        Product existing = product(existingProductId, existingSkuId);
        Mockito.when(productRepository.findByIdForUpdate(existingProductId)).thenReturn(Optional.of(existing));
        Mockito.when(taxRepository.findByIdForUpdate(TAX_ID))
                .thenReturn(Optional.of(new TaxClassification(TAX_ID, "T", "税分類", MasterStatus.ACTIVE, 1, NOW)));

        Sku updated = service.updateSku(existingProductId, existing.lookupSku(existingSkuId), 0);

        Assertions.assertThat(updated.id()).isEqualTo(existingSkuId);
        Assertions.assertThat(updated.productId()).isEqualTo(existingProductId);
        Assertions.assertThat(updated.version()).isEqualTo(1);
        Mockito.verify(productRepository).update(Mockito.argThat(product -> product.id().equals(existingProductId)
                && product.version() == 1), Mockito.eq(0L));
    }

    @Test
    @DisplayName("古いSKU版では参照ロックや保存へ進まない")
    void rejectsStaleSkuVersion() {
        Product existing = product(PRODUCT_ID, SKU_ID);
        Mockito.when(productRepository.findByIdForUpdate(PRODUCT_ID)).thenReturn(Optional.of(existing));

        Assertions.assertThatThrownBy(() -> service.updateSku(PRODUCT_ID, existing.lookupSku(SKU_ID), 1))
                .isInstanceOf(IllegalStateException.class);
        Mockito.verifyNoInteractions(taxRepository);
        Mockito.verify(productRepository, Mockito.never()).update(Mockito.any(Product.class), Mockito.anyLong());
    }

    private static Product product(UUID productId, UUID skuId) {
        Sku sku = new Sku(skuId, productId, "S", null, "赤", null, TAX_ID,
                new StandardPrice(1000, StandardPriceType.INCLUSIVE), true, false, MasterStatus.ACTIVE, 0, NOW);
        return new Product(productId, "P", "商品", BRAND_ID, CATEGORY_ID, MasterStatus.ACTIVE, 0, NOW, List.of(sku));
    }
}
