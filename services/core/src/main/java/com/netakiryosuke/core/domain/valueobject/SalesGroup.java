package com.netakiryosuke.core.domain.valueobject;

import com.netakiryosuke.core.domain.validation.CodePointLength;
import com.netakiryosuke.core.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;

public record SalesGroup(
        @NotNull
        SalesGrouping groupBy,
        @NotNull
        @CodePointLength(max = 100)
        String key,
        @NotNull
        @CodePointLength(max = 200)
        String label) {

    public SalesGroup(SalesGrouping groupBy, String key, String label) {
        this.groupBy = groupBy;
        this.key = key;
        this.label = label;
        DomainValidator.validate(this);
        if ((groupBy == SalesGrouping.SKU || groupBy == SalesGrouping.CATEGORY)
                && !key.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {
            throw new IllegalArgumentException("Invalid sales group identifier");
        }
    }
}
