package com.netakiryosuke.productmaster.domain.entity;

import com.netakiryosuke.productmaster.domain.validation.CodePointLength;
import com.netakiryosuke.productmaster.domain.validation.DomainValidator;
import com.netakiryosuke.productmaster.domain.validation.NoControlCharacters;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public record Product(
        @NotNull
        UUID id,
        @NotBlank
        @CodePointLength(max = 64)
        @NoControlCharacters
        String code,
        @NotBlank
        @CodePointLength(max = 200)
        @NoControlCharacters
        String name,
        @NotNull
        UUID brandId,
        @NotNull
        UUID categoryId,
        @NotNull
        MasterStatus status,
        @PositiveOrZero
        long version,
        @NotNull
        Instant updatedAt,
        @NotNull
        @Size(min = 1, max = 100)
        List<@NotNull @Valid Sku> skus
) {
    public Product(UUID id, String code, String name, UUID brandId, UUID categoryId,
            MasterStatus status, long version, Instant updatedAt, List<Sku> skus) {
        this.id = id;
        this.code = code;
        this.name = name;
        this.brandId = brandId;
        this.categoryId = categoryId;
        this.status = status;
        this.version = version;
        this.updatedAt = updatedAt;
        this.skus = skus == null ? null : Collections.unmodifiableList(new ArrayList<>(skus));
        DomainValidator.validate(this);
        validateSkus();
    }

    private void validateSkus() {
        Set<UUID> skuIds = new HashSet<>();
        Set<String> skuCodes = new HashSet<>();
        Set<String> jans = new HashSet<>();
        Set<Variation> variations = new HashSet<>();
        boolean activeSkuExists = false;
        for (Sku sku : skus) {
            if (!id.equals(sku.productId())) {
                throw new IllegalArgumentException("SKU belongs to another product");
            }
            if (!skuIds.add(sku.id()) || !skuCodes.add(sku.code())
                    || (sku.jan() != null && !jans.add(sku.jan()))
                    || !variations.add(new Variation(sku.color(), sku.size()))) {
                throw new IllegalArgumentException("Duplicate SKU identity or variation");
            }
            activeSkuExists = activeSkuExists || sku.status() == MasterStatus.ACTIVE;
        }
        if ((status == MasterStatus.ACTIVE && !activeSkuExists)
                || (status == MasterStatus.RETIRED && activeSkuExists)) {
            throw new IllegalArgumentException("Product and SKU states are inconsistent");
        }
    }

    public Product update(String name, UUID brandId, UUID categoryId, Instant now) {
        requireActive();
        return new Product(id, code, name, brandId, categoryId, status, Math.incrementExact(version), now, skus);
    }

    public Product addSku(Sku sku, Instant now) {
        requireActive();
        if (sku.status() != MasterStatus.ACTIVE || sku.version() != 0) {
            throw new IllegalArgumentException("New SKU must be active with its initial version");
        }
        List<Sku> updatedSkus = new ArrayList<>(skus);
        updatedSkus.add(sku);
        return withSkus(updatedSkus, now);
    }

    public Product updateSku(Sku candidate, Instant now) {
        requireActive();
        Sku current = lookupSku(candidate.id());
        return replaceSku(current.update(candidate, now), now);
    }

    public Product retireSku(UUID skuId, Instant now) {
        requireActive();
        Sku current = lookupSku(skuId);
        if (current.status() == MasterStatus.RETIRED) {
            return this;
        }
        if (skus.stream().filter(sku -> sku.status() == MasterStatus.ACTIVE).count() == 1) {
            throw new IllegalStateException("Cannot retire the last active SKU");
        }
        return replaceSku(current.retire(now), now);
    }

    public Sku lookupSku(UUID skuId) {
        return skus.stream().filter(sku -> sku.id().equals(skuId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("SKU not found in product"));
    }

    public Product retire(Instant now) {
        if (status == MasterStatus.RETIRED) {
            return this;
        }
        List<Sku> retiredSkus = skus.stream().map(sku -> sku.retire(now)).toList();
        return new Product(id, code, name, brandId, categoryId, MasterStatus.RETIRED,
                Math.incrementExact(version), now, retiredSkus);
    }

    private Product replaceSku(Sku replacement, Instant now) {
        List<Sku> updatedSkus = skus.stream()
                .map(sku -> sku.id().equals(replacement.id()) ? replacement : sku).toList();
        return withSkus(updatedSkus, now);
    }

    private Product withSkus(List<Sku> updatedSkus, Instant now) {
        return new Product(id, code, name, brandId, categoryId, status,
                Math.incrementExact(version), now, updatedSkus);
    }

    private void requireActive() {
        if (status != MasterStatus.ACTIVE) {
            throw new IllegalStateException("Retired product cannot be changed");
        }
    }

    private record Variation(String color, String size) {
    }
}
