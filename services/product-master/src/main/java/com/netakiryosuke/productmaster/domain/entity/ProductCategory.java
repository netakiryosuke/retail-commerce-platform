package com.netakiryosuke.productmaster.domain.entity;

import com.netakiryosuke.productmaster.domain.validation.CodePointLength;
import com.netakiryosuke.productmaster.domain.validation.DomainValidator;
import com.netakiryosuke.productmaster.domain.validation.NoControlCharacters;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.util.UUID;

public record ProductCategory(
        @NotNull
        UUID id,
        @NotBlank
        @CodePointLength(max = 64)
        @NoControlCharacters
        String code,
        @NotBlank
        @CodePointLength(max = 100)
        @NoControlCharacters
        String name,
        UUID parentId,
        @NotNull
        MasterStatus status,
        @PositiveOrZero
        long version,
        @NotNull
        Instant updatedAt
) {
    public ProductCategory(UUID id, String code, String name, UUID parentId, MasterStatus status, long version, Instant updatedAt) {
        this.id = id;
        this.code = code;
        this.name = name;
        this.parentId = parentId;
        this.status = status;
        this.version = version;
        this.updatedAt = updatedAt;
        DomainValidator.validate(this);
        if (id.equals(parentId)) {
            throw new IllegalArgumentException("Category cannot be its own parent");
        }
    }

    public ProductCategory update(String name, UUID parentId, Instant now) {
        if (status != MasterStatus.ACTIVE) {
            throw new IllegalStateException("Retired master cannot be updated");
        }
        return new ProductCategory(id, code, name, parentId, status, Math.incrementExact(version), now);
    }

    public ProductCategory retire(Instant now) {
        if (status == MasterStatus.RETIRED) {
            return this;
        }
        return new ProductCategory(id, code, name, parentId, MasterStatus.RETIRED, Math.incrementExact(version), now);
    }
}
