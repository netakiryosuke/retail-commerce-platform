package com.netakiryosuke.productmaster.domain.valueobject;

import com.netakiryosuke.productmaster.domain.validation.DomainValidator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.Locale;

public record ProductImportError(
        @Min(2)
        @Max(1001)
        int rowNumber,
        @NotNull
        Column column,
        @NotNull
        Reason reason
) {
    public ProductImportError(int rowNumber, Column column, Reason reason) {
        this.rowNumber = rowNumber;
        this.column = column;
        this.reason = reason;
        DomainValidator.validate(this);
    }

    public String columnName() {
        return column.name().toLowerCase(Locale.ROOT);
    }

    public enum Column {
        PRODUCT_OPERATION, PRODUCT_NAME, BRAND_CODE, CATEGORY_CODE, SKU_OPERATION, SKU_CODE, JAN, COLOR
    }

    public enum Reason {
        PRODUCT_ATTRIBUTES_MISMATCH, INVALID_OPERATION_COMBINATION, DUPLICATE_SKU_CODE,
        DUPLICATE_JAN, DUPLICATE_VARIATION, SKU_LIMIT_EXCEEDED
    }
}
