package com.netakiryosuke.productmaster.infrastructure.csv;

import com.netakiryosuke.productmaster.domain.validation.DomainValidator;
import com.netakiryosuke.productmaster.domain.validation.JanCheckDigit;
import com.netakiryosuke.productmaster.domain.valueobject.ProductImportOperation;
import com.netakiryosuke.productmaster.domain.valueobject.ProductImportRow;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPrice;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPriceType;
import com.netakiryosuke.productmaster.infrastructure.csv.ProductImportCsvReader.ParsedCsv;
import com.netakiryosuke.productmaster.infrastructure.csv.ProductImportCsvReader.RawRow;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

@Component
public final class ProductImportRowParser {
    public TypedRows parse(ParsedCsv csv) {
        List<ProductImportRow> rows = new ArrayList<>();
        List<RowError> errors = new ArrayList<>();
        for (RawRow rawRow : csv.rows()) {
            try {
                rows.add(parseRow(rawRow));
            } catch (CellFailure failure) {
                errors.add(new RowError(rawRow.rowNumber(), failure.column.name().toLowerCase(Locale.ROOT),
                        failure.reason));
            }
        }
        return new TypedRows(errors.isEmpty() ? rows : List.of(), errors);
    }

    private ProductImportRow parseRow(RawRow row) {
        return new ProductImportRow(
                row.rowNumber(),
                operation(row, Column.PRODUCT_OPERATION),
                requiredText(row, Column.PRODUCT_CODE, "productCode"),
                requiredText(row, Column.PRODUCT_NAME, "productName"),
                requiredText(row, Column.BRAND_CODE, "brandCode"),
                requiredText(row, Column.CATEGORY_CODE, "categoryCode"),
                operation(row, Column.SKU_OPERATION),
                requiredText(row, Column.SKU_CODE, "skuCode"),
                jan(row),
                optionalText(row, Column.COLOR, "color"),
                optionalText(row, Column.SIZE, "size"),
                requiredText(row, Column.TAX_CLASSIFICATION_CODE, "taxClassificationCode"),
                new StandardPrice(priceYen(row), priceType(row)),
                booleanValue(row, Column.POINT_EARN_ALLOWED),
                booleanValue(row, Column.POINT_REDEEM_ALLOWED));
    }

    private String required(RawRow row, Column column) {
        String value = row.cells().get(column.ordinal());
        if (value.isEmpty()) {
            throw new CellFailure(column, Reason.REQUIRED);
        }
        return value;
    }

    private String requiredText(RawRow row, Column column, String property) {
        return validatedText(required(row, column), column, property);
    }

    private String optionalText(RawRow row, Column column, String property) {
        String value = row.cells().get(column.ordinal());
        return validatedText(value.isEmpty() ? null : value, column, property);
    }

    private String validatedText(String value, Column column, String property) {
        if (!DomainValidator.isValidValue(ProductImportRow.class, property, value)) {
            throw new CellFailure(column, Reason.INVALID_TEXT);
        }
        return value;
    }

    private ProductImportOperation operation(RawRow row, Column column) {
        return switch (required(row, column)) {
            case "CREATE" -> ProductImportOperation.CREATE;
            case "UPDATE" -> ProductImportOperation.UPDATE;
            default -> throw new CellFailure(column, Reason.INVALID_OPERATION);
        };
    }

    private String jan(RawRow row) {
        String value = row.cells().get(Column.JAN.ordinal());
        if (value.isEmpty()) {
            return null;
        }
        if (!DomainValidator.isValidValue(ProductImportRow.class, "jan", value) || !JanCheckDigit.matches(value)) {
            throw new CellFailure(Column.JAN, Reason.INVALID_JAN);
        }
        return value;
    }

    private long priceYen(RawRow row) {
        String value = required(row, Column.STANDARD_PRICE_YEN);
        long yen = 0;
        for (int index = 0; index < value.length(); index++) {
            int digit = value.charAt(index) - '0';
            if (digit < 0 || digit > 9 || yen > (StandardPrice.MAX_YEN - digit) / 10) {
                throw new CellFailure(Column.STANDARD_PRICE_YEN, Reason.INVALID_PRICE);
            }
            yen = yen * 10 + digit;
        }
        return yen;
    }

    private StandardPriceType priceType(RawRow row) {
        return switch (required(row, Column.STANDARD_PRICE_TYPE)) {
            case "INCLUSIVE" -> StandardPriceType.INCLUSIVE;
            case "EXCLUSIVE" -> StandardPriceType.EXCLUSIVE;
            default -> throw new CellFailure(Column.STANDARD_PRICE_TYPE, Reason.INVALID_PRICE_TYPE);
        };
    }

    private boolean booleanValue(RawRow row, Column column) {
        return switch (required(row, column)) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new CellFailure(column, Reason.INVALID_BOOLEAN);
        };
    }

    private enum Column {
        PRODUCT_OPERATION, PRODUCT_CODE, PRODUCT_NAME, BRAND_CODE, CATEGORY_CODE,
        SKU_OPERATION, SKU_CODE, JAN, COLOR, SIZE, TAX_CLASSIFICATION_CODE,
        STANDARD_PRICE_YEN, STANDARD_PRICE_TYPE, POINT_EARN_ALLOWED, POINT_REDEEM_ALLOWED
    }

    public enum Reason {
        REQUIRED, INVALID_OPERATION, INVALID_TEXT, INVALID_JAN, INVALID_PRICE, INVALID_PRICE_TYPE, INVALID_BOOLEAN
    }

    public record RowError(int rowNumber, String columnName, Reason reason) {
    }

    public record TypedRows(List<ProductImportRow> rows, List<RowError> errors) {
        public TypedRows {
            rows = List.copyOf(rows);
            errors = List.copyOf(errors);
            if (!rows.isEmpty() && !errors.isEmpty()) {
                throw new IllegalArgumentException("Invalid CSV typing result");
            }
        }
    }

    private static final class CellFailure extends IllegalArgumentException {
        private final Column column;
        private final Reason reason;

        private CellFailure(Column column, Reason reason) {
            super(reason.name());
            this.column = column;
            this.reason = reason;
        }
    }
}
