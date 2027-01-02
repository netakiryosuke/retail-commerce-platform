package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.validation.CodePointLength;
import com.netakiryosuke.ec.domain.validation.DomainValidator;
import com.netakiryosuke.ec.domain.valueobject.EcCategoryLink;
import com.netakiryosuke.ec.domain.valueobject.EcImageLink;
import com.netakiryosuke.ec.domain.valueobject.EcProductStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record EcProduct(
        @NotNull
        UUID id,
        @NotNull
        UUID masterProductId,
        @NotNull
        @CodePointLength(min = 1, max = 150)
        String title,
        @NotNull
        @CodePointLength(min = 1, max = 5000)
        String description,
        @NotNull
        EcProductStatus status,
        Instant publishedFrom,
        Instant publishedTo,
        UUID representativeSkuId,
        @NotNull
        @Size(max = 100)
        List<@NotNull @Valid EcSku> skus,
        @NotNull
        @Size(max = 100)
        List<@NotNull @Valid EcCategoryLink> categoryLinks,
        @NotNull
        @Size(max = 100)
        List<@NotNull @Valid EcImageLink> imageLinks,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long version
) {
    public EcProduct(UUID id, UUID masterProductId, String title, String description, EcProductStatus status,
            Instant publishedFrom, Instant publishedTo, UUID representativeSkuId, List<EcSku> skus,
            List<EcCategoryLink> categoryLinks, List<EcImageLink> imageLinks, long version) {
        this.id = id;
        this.masterProductId = masterProductId;
        this.title = title;
        this.description = description;
        this.status = status;
        this.publishedFrom = publishedFrom;
        this.publishedTo = publishedTo;
        this.representativeSkuId = representativeSkuId;
        this.skus = ordered(skus, Comparator.comparing(EcSku::skuId));
        this.categoryLinks = ordered(categoryLinks, Comparator.comparing(EcCategoryLink::ecCategoryId));
        this.imageLinks = ordered(imageLinks, Comparator.comparingInt(EcImageLink::position));
        this.version = version;
        DomainValidator.validate(this);
        if (publishedFrom != null && publishedTo != null && !publishedTo.isAfter(publishedFrom)) {
            throw new IllegalArgumentException("EC商品の掲載期間が不正です");
        }
        if (this.skus.stream().anyMatch(ecSku -> !id.equals(ecSku.ecProductId()))
                || this.skus.stream().map(EcSku::skuId).distinct().count() != this.skus.size()
                || this.categoryLinks.stream().anyMatch(categoryLink -> !id.equals(categoryLink.ecProductId()))
                || this.categoryLinks.stream().map(EcCategoryLink::ecCategoryId).distinct().count()
                        != this.categoryLinks.size()
                || this.imageLinks.stream().map(EcImageLink::position).distinct().count() != this.imageLinks.size()) {
            throw new IllegalArgumentException("EC商品の所属またはリンクが不整合です");
        }
        if (representativeSkuId == null && status != EcProductStatus.DRAFT
                || representativeSkuId != null
                        && this.skus.stream().noneMatch(ecSku -> representativeSkuId.equals(ecSku.skuId()))) {
            throw new IllegalArgumentException("EC商品の代表SKUが不整合です");
        }
    }

    private static <T> List<T> ordered(List<T> source, Comparator<T> comparator) {
        if (source == null) {
            throw new IllegalArgumentException("EC商品の関連情報がありません");
        }
        List<T> ordered = new ArrayList<>(source);
        ordered.sort(Comparator.nullsLast(comparator));
        return Collections.unmodifiableList(ordered);
    }

    /**
     * 掲載設定のみを評価する。公開レプリカの有効性と鮮度、代表SKU・価格・在庫の
     * 評価に成功するまでは、公開・販売可能とみなしてはならない。
     */
    public boolean locallyPublishedAt(Instant effectiveAt) {
        Objects.requireNonNull(effectiveAt);
        return status == EcProductStatus.PUBLISHED
                && (publishedFrom == null || !effectiveAt.isBefore(publishedFrom))
                && (publishedTo == null || effectiveAt.isBefore(publishedTo));
    }
}
