package com.netakiryosuke.core.domain.valueobject;

import com.netakiryosuke.core.domain.validation.CodePointLength;
import com.netakiryosuke.core.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record ProductSnapshot(
        @NotNull
        UUID skuId,
        @NotNull
        UUID commonCategoryId,
        @NotBlank
        @CodePointLength(max = 200)
        String skuName,
        @NotBlank
        @CodePointLength(max = 200)
        String categoryName) {

    public ProductSnapshot(UUID skuId, UUID commonCategoryId, String skuName, String categoryName) {
        this.skuId = skuId;
        this.commonCategoryId = commonCategoryId;
        this.skuName = skuName;
        this.categoryName = categoryName;
        DomainValidator.validate(this);
    }
}
