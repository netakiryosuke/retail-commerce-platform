package com.netakiryosuke.productmaster.domain.valueobject;

import com.netakiryosuke.productmaster.domain.validation.CodePointLength;
import com.netakiryosuke.productmaster.domain.validation.DomainValidator;
import com.netakiryosuke.productmaster.domain.validation.JanCheckDigit;
import com.netakiryosuke.productmaster.domain.validation.NoControlCharacters;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record ProductImportRow(
        @Min(2)
        @Max(1001)
        int rowNumber,
        @NotNull
        ProductImportOperation productOperation,
        @NotBlank
        @CodePointLength(max = 64)
        @NoControlCharacters
        String productCode,
        @NotBlank
        @CodePointLength(max = 200)
        @NoControlCharacters
        String productName,
        @NotBlank
        @CodePointLength(max = 64)
        @NoControlCharacters
        String brandCode,
        @NotBlank
        @CodePointLength(max = 64)
        @NoControlCharacters
        String categoryCode,
        @NotNull
        ProductImportOperation skuOperation,
        @NotBlank
        @CodePointLength(max = 64)
        @NoControlCharacters
        String skuCode,
        @Pattern(regexp = "(?:[0-9]{8}|[0-9]{13})")
        String jan,
        @CodePointLength(max = 64)
        @NoControlCharacters
        String color,
        @CodePointLength(max = 64)
        @NoControlCharacters
        String size,
        @NotBlank
        @CodePointLength(max = 64)
        @NoControlCharacters
        String taxClassificationCode,
        @NotNull
        @Valid
        StandardPrice standardPrice,
        @NotNull
        Boolean pointEarnAllowed,
        @NotNull
        Boolean pointRedeemAllowed
) {
    public ProductImportRow(int rowNumber, ProductImportOperation productOperation, String productCode, String productName,
            String brandCode, String categoryCode, ProductImportOperation skuOperation, String skuCode, String jan,
            String color, String size, String taxClassificationCode, StandardPrice standardPrice,
            Boolean pointEarnAllowed, Boolean pointRedeemAllowed) {
        this.rowNumber = rowNumber;
        this.productOperation = productOperation;
        this.productCode = productCode;
        this.productName = productName;
        this.brandCode = brandCode;
        this.categoryCode = categoryCode;
        this.skuOperation = skuOperation;
        this.skuCode = skuCode;
        this.jan = jan;
        this.color = color;
        this.size = size;
        this.taxClassificationCode = taxClassificationCode;
        this.standardPrice = standardPrice;
        this.pointEarnAllowed = pointEarnAllowed;
        this.pointRedeemAllowed = pointRedeemAllowed;
        DomainValidator.validate(this);
        if (jan != null && !JanCheckDigit.matches(jan)) {
            throw new IllegalArgumentException("Invalid JAN check digit");
        }
    }

    @Override
    public String toString() {
        return "ProductImportRow[redacted]";
    }
}
