package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.Product;
import com.netakiryosuke.productmaster.domain.entity.Sku;
import com.netakiryosuke.productmaster.domain.repository.BrandRepository;
import com.netakiryosuke.productmaster.domain.repository.ProductCategoryRepository;
import com.netakiryosuke.productmaster.domain.repository.ProductRepository;
import com.netakiryosuke.productmaster.domain.repository.TaxClassificationRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

// 未配線候補。正式な公開メソッドにする前にMethod Securityと冪等性・監査を同じTXに接続する。
class ProductApplicationService {
    private final ProductRepository productRepository;
    private final BrandRepository brandRepository;
    private final ProductCategoryRepository productCategoryRepository;
    private final TaxClassificationRepository taxClassificationRepository;
    private final Clock clock;

    ProductApplicationService(ProductRepository productRepository, BrandRepository brandRepository,
            ProductCategoryRepository productCategoryRepository,
            TaxClassificationRepository taxClassificationRepository,
            Clock clock) {
        this.productRepository = productRepository;
        this.brandRepository = brandRepository;
        this.productCategoryRepository = productCategoryRepository;
        this.taxClassificationRepository = taxClassificationRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Product lookup(UUID productId) {
        return loadProduct(productId);
    }

    @Transactional(readOnly = true)
    public Sku lookupSku(UUID productId, UUID skuId) {
        return loadProduct(productId).lookupSku(skuId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Product register(Product product) {
        if (product.status() != MasterStatus.ACTIVE || product.version() != 0
                || product.skus().stream().anyMatch(sku -> sku.status() != MasterStatus.ACTIVE || sku.version() != 0)) {
            throw new IllegalArgumentException("Initial product and SKU states are invalid");
        }
        requireActiveBrand(product.brandId());
        requireActiveCategory(product.categoryId());
        requireActiveTaxClassifications(product.skus().stream().map(Sku::taxClassificationId).toList());

        UUID productId = product.id();
        requireNewIdentifier(productId);
        Instant now = clock.instant();
        List<Sku> initialSkus = product.skus().stream().map(sku -> newSku(sku, productId, now)).toList();
        Product registered = new Product(productId, product.code(), product.name(), product.brandId(),
                product.categoryId(), MasterStatus.ACTIVE, 0, now, initialSkus);
        productRepository.insert(registered);
        return registered;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Product update(Product product, long expectedVersion) {
        Product current = lockProduct(product.id());
        requireVersion(current.version(), expectedVersion);
        if (!current.code().equals(product.code())) {
            throw new IllegalArgumentException("Product code cannot change");
        }
        requireActiveBrand(product.brandId());
        requireActiveCategory(product.categoryId());
        Product updated = current.update(product.name(), product.brandId(), product.categoryId(), clock.instant());
        productRepository.update(updated, current.version());
        return updated;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Sku addSku(UUID productId, Sku sku) {
        Product current = lockProduct(productId);
        if (!productId.equals(sku.productId()) || sku.status() != MasterStatus.ACTIVE || sku.version() != 0) {
            throw new IllegalArgumentException("New SKU state or ownership is invalid");
        }
        requireActiveTaxClassifications(List.of(sku.taxClassificationId()));
        Instant now = clock.instant();
        Sku registeredSku = newSku(sku, productId, now);
        Product updated = current.addSku(registeredSku, now);
        productRepository.update(updated, current.version());
        return registeredSku;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Sku updateSku(UUID productId, Sku sku, long expectedSkuVersion) {
        Product current = lockProduct(productId);
        Sku currentSku = current.lookupSku(sku.id());
        requireVersion(currentSku.version(), expectedSkuVersion);
        requireActiveTaxClassifications(List.of(sku.taxClassificationId()));
        Product updated = current.updateSku(sku, clock.instant());
        productRepository.update(updated, current.version());
        return updated.lookupSku(sku.id());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void retireSku(UUID productId, UUID skuId, long expectedSkuVersion) {
        Product current = lockProduct(productId);
        requireVersion(current.lookupSku(skuId).version(), expectedSkuVersion);
        Product updated = current.retireSku(skuId, clock.instant());
        if (updated != current) {
            productRepository.update(updated, current.version());
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void retire(UUID productId, long expectedVersion) {
        Product current = lockProduct(productId);
        requireVersion(current.version(), expectedVersion);
        Product retired = current.retire(clock.instant());
        if (retired != current) {
            productRepository.update(retired, current.version());
        }
    }

    private Product loadProduct(UUID productId) {
        return productRepository.findById(productId)
                .orElseThrow(() -> new IllegalArgumentException("Product not found"));
    }

    private Product lockProduct(UUID productId) {
        return productRepository.findByIdForUpdate(productId)
                .orElseThrow(() -> new IllegalArgumentException("Product not found"));
    }

    private void requireActiveBrand(UUID brandId) {
        if (brandRepository.findByIdForUpdate(brandId)
                .filter(brand -> brand.status() == MasterStatus.ACTIVE).isEmpty()) {
            throw new IllegalStateException("Brand is not active");
        }
    }

    private void requireActiveCategory(UUID categoryId) {
        if (productCategoryRepository.findByIdForUpdate(categoryId)
                .filter(category -> category.status() == MasterStatus.ACTIVE).isEmpty()) {
            throw new IllegalStateException("Category is not active");
        }
    }

    private void requireActiveTaxClassifications(List<UUID> taxClassificationIds) {
        // 複数SKUで複数分類を参照する時も取得順序を固定する。
        for (UUID taxClassificationId : taxClassificationIds.stream().distinct().sorted().toList()) {
            if (taxClassificationRepository.findByIdForUpdate(taxClassificationId)
                    .filter(classification -> classification.status() == MasterStatus.ACTIVE).isEmpty()) {
                throw new IllegalStateException("Tax classification is not active");
            }
        }
    }

    private Sku newSku(Sku sku, UUID productId, Instant now) {
        requireNewIdentifier(sku.id());
        return new Sku(sku.id(), productId, sku.code(), sku.jan(), sku.color(), sku.size(),
                sku.taxClassificationId(), sku.standardPrice(), sku.pointEarnAllowed(), sku.pointRedeemAllowed(),
                MasterStatus.ACTIVE, 0, now);
    }

    private static void requireNewIdentifier(UUID id) {
        if (id.version() != 7 || id.variant() != 2) {
            throw new IllegalArgumentException("New master identifiers must be UUIDv7");
        }
    }

    private static void requireVersion(long actualVersion, long expectedVersion) {
        if (actualVersion != expectedVersion) {
            throw new IllegalStateException("Resource version conflict");
        }
    }
}
