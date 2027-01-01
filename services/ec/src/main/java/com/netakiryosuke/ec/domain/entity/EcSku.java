package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import com.netakiryosuke.ec.domain.valueobject.EcImageLink;
import com.netakiryosuke.ec.domain.valueobject.EcSkuState;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public record EcSku(
        @NotNull
        UUID ecProductId,
        @NotNull
        UUID skuId,
        @NotNull
        EcSkuState state,
        boolean sellEnabled,
        boolean pointEarnAllowed,
        boolean pointRedeemAllowed,
        @NotNull
        @Size(max = 100)
        List<@NotNull @Valid EcImageLink> imageLinks,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long version
) {
    public EcSku(UUID ecProductId, UUID skuId, EcSkuState state, boolean sellEnabled, boolean pointEarnAllowed,
            boolean pointRedeemAllowed, List<EcImageLink> imageLinks, long version) {
        this.ecProductId = ecProductId;
        this.skuId = skuId;
        this.state = state;
        this.sellEnabled = sellEnabled;
        this.pointEarnAllowed = pointEarnAllowed;
        this.pointRedeemAllowed = pointRedeemAllowed;
        this.imageLinks = orderedLinks(imageLinks);
        this.version = version;
        DomainValidator.validate(this);
        if (this.imageLinks.stream().map(EcImageLink::position).distinct().count() != this.imageLinks.size()) {
            throw new IllegalArgumentException("EC SKUの画像リンク位置が重複しています");
        }
    }

    private static List<EcImageLink> orderedLinks(List<EcImageLink> imageLinks) {
        if (imageLinks == null) {
            throw new IllegalArgumentException("EC SKUの画像リンクは必須です");
        }
        List<EcImageLink> ordered = new ArrayList<>(imageLinks);
        ordered.sort(Comparator.nullsLast(Comparator.comparingInt(EcImageLink::position)));
        return Collections.unmodifiableList(ordered);
    }

    /**
     * EC固有のSKU状態だけを判定する。商品掲載期間、マスタの有効性・同期状態、
     * 価格、在庫を含む公開・購入可否の判定には使用しない。
     */
    public boolean locallySellable() {
        return state == EcSkuState.ACTIVE && sellEnabled;
    }

    public boolean effectivePointEarnAllowed(boolean masterPointEarnAllowed) {
        return pointEarnAllowed && masterPointEarnAllowed;
    }

    public boolean effectivePointRedeemAllowed(boolean masterPointRedeemAllowed) {
        return pointRedeemAllowed && masterPointRedeemAllowed;
    }
}
