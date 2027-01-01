package com.netakiryosuke.productmaster.domain.entity;

import com.netakiryosuke.productmaster.domain.validation.CodePointLength;
import com.netakiryosuke.productmaster.domain.validation.DomainValidator;
import com.netakiryosuke.productmaster.domain.validation.NoControlCharacters;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPrice;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record Sku(
        @NotNull
        UUID id,
        @NotNull
        UUID productId,
        @NotBlank
        @CodePointLength(max = 64)
        @NoControlCharacters
        String code,
        @Pattern(regexp = "(?:[0-9]{8}|[0-9]{13})")
        String jan,
        @CodePointLength(max = 64)
        @NoControlCharacters
        String color,
        @CodePointLength(max = 64)
        @NoControlCharacters
        String size,
        @NotNull
        UUID taxClassificationId,
        @NotNull
        @Valid
        StandardPrice standardPrice,
        @NotNull
        Boolean pointEarnAllowed,
        @NotNull
        Boolean pointRedeemAllowed,
        @NotNull
        MasterStatus status,
        @PositiveOrZero
        long version,
        @NotNull
        Instant updatedAt
) {
    public Sku(UUID id, UUID productId, String code, String jan, String color, String size,
            UUID taxClassificationId, StandardPrice standardPrice, Boolean pointEarnAllowed,
            Boolean pointRedeemAllowed, MasterStatus status, long version, Instant updatedAt) {
        this.id = id;
        this.productId = productId;
        this.code = code;
        this.jan = jan;
        this.color = color;
        this.size = size;
        this.taxClassificationId = taxClassificationId;
        this.standardPrice = standardPrice;
        this.pointEarnAllowed = pointEarnAllowed;
        this.pointRedeemAllowed = pointRedeemAllowed;
        this.status = status;
        this.version = version;
        this.updatedAt = updatedAt;
        DomainValidator.validate(this);
        if (jan != null && !hasValidJanCheckDigit(jan)) {
            throw new IllegalArgumentException("Invalid JAN check digit");
        }
    }

    private static boolean hasValidJanCheckDigit(String jan) {
        int sum = 0;
        int weight = 3;
        for (int index = jan.length() - 2; index >= 0; index--) {
            sum += (jan.charAt(index) - '0') * weight;
            weight = 4 - weight;
        }
        return (10 - sum % 10) % 10 == jan.charAt(jan.length() - 1) - '0';
    }

    Sku update(Sku candidate, Instant now) {
        if (status != MasterStatus.ACTIVE || candidate.status() != MasterStatus.ACTIVE) {
            throw new IllegalStateException("Retired SKU cannot be updated");
        }
        if (!id.equals(candidate.id()) || !productId.equals(candidate.productId())
                || !Objects.equals(code, candidate.code())) {
            throw new IllegalArgumentException("SKU identity cannot change");
        }
        return new Sku(id, productId, code, candidate.jan(), candidate.color(), candidate.size(),
                candidate.taxClassificationId(), candidate.standardPrice(), candidate.pointEarnAllowed(),
                candidate.pointRedeemAllowed(), status, Math.incrementExact(version), now);
    }

    Sku retire(Instant now) {
        if (status == MasterStatus.RETIRED) {
            return this;
        }
        return new Sku(id, productId, code, jan, color, size, taxClassificationId, standardPrice,
                pointEarnAllowed, pointRedeemAllowed, MasterStatus.RETIRED, Math.incrementExact(version), now);
    }
}
