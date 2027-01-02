package com.netakiryosuke.core.domain.valueobject;

import com.netakiryosuke.core.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;

public record MarginSummary(
        @NotNull
        SalesGroup group,
        @NotNull
        MarginAmounts amounts) {

    public MarginSummary(SalesGroup group, MarginAmounts amounts) {
        this.group = group;
        this.amounts = amounts;
        DomainValidator.validate(this);
    }

    @Override
    public String toString() {
        return "MarginSummary[redacted]";
    }
}
