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

public record TaxClassification(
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
        @NotNull
        MasterStatus status,
        @PositiveOrZero
        long version,
        @NotNull
        Instant updatedAt
) {
    public TaxClassification(UUID id, String code, String name, MasterStatus status, long version, Instant updatedAt) {
        this.id = id;
        this.code = code;
        this.name = name;
        this.status = status;
        this.version = version;
        this.updatedAt = updatedAt;
        DomainValidator.validate(this);
    }

    public TaxClassification update(String name, Instant now) {
        if (status != MasterStatus.ACTIVE) {
            throw new IllegalStateException("Retired master cannot be updated");
        }
        return new TaxClassification(id, code, name, status, Math.incrementExact(version), now);
    }

    public TaxClassification retire(Instant now) {
        if (status == MasterStatus.RETIRED) {
            return this;
        }
        return new TaxClassification(id, code, name, MasterStatus.RETIRED, Math.incrementExact(version), now);
    }
}
