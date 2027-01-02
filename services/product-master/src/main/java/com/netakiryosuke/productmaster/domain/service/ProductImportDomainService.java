package com.netakiryosuke.productmaster.domain.service;

import com.netakiryosuke.productmaster.domain.valueobject.ProductImportError;
import com.netakiryosuke.productmaster.domain.valueobject.ProductImportError.Column;
import com.netakiryosuke.productmaster.domain.valueobject.ProductImportError.Reason;
import com.netakiryosuke.productmaster.domain.valueobject.ProductImportOperation;
import com.netakiryosuke.productmaster.domain.valueobject.ProductImportRow;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

@Service
public final class ProductImportDomainService {
    private static final Comparator<ProductImportError> ERROR_PRIORITY = Comparator
            .comparing(ProductImportError::column).thenComparing(ProductImportError::reason);

    /**
     * 全行の型付けに成功したファイルだけを検証する。既存商品の状態や版を照合する検証とは別に、
     * ファイル内の競合だけを安全な固定理由で返す。エラーが一つでもあれば全件を適用不可とする。
     */
    public List<ProductImportError> validateFileRows(List<ProductImportRow> rows) {
        List<ProductImportRow> sortedRows = List.copyOf(rows).stream()
                .sorted(Comparator.comparingInt(ProductImportRow::rowNumber)).toList();
        if (sortedRows.isEmpty()
                || sortedRows.stream().map(ProductImportRow::rowNumber).distinct().count() != sortedRows.size()) {
            throw new IllegalArgumentException("Invalid typed CSV rows");
        }

        Map<Integer, ProductImportError> errors = new TreeMap<>();
        for (ProductImportRow row : sortedRows) {
            if (row.productOperation() == ProductImportOperation.CREATE
                    && row.skuOperation() == ProductImportOperation.UPDATE) {
                addError(errors, row, Column.SKU_OPERATION, Reason.INVALID_OPERATION_COMBINATION);
            }
        }

        addDuplicateErrors(errors, sortedRows, ProductImportRow::skuCode,
                Column.SKU_CODE, Reason.DUPLICATE_SKU_CODE);
        addDuplicateErrors(errors, sortedRows.stream().filter(row -> row.jan() != null).toList(),
                ProductImportRow::jan, Column.JAN, Reason.DUPLICATE_JAN);

        Map<String, List<ProductImportRow>> products = sortedRows.stream()
                .collect(Collectors.groupingBy(ProductImportRow::productCode));
        for (List<ProductImportRow> productRows : products.values()) {
            validateProductRows(errors, productRows);
        }
        return List.copyOf(errors.values());
    }

    private void validateProductRows(Map<Integer, ProductImportError> errors, List<ProductImportRow> rows) {
        ProductImportRow first = rows.getFirst();
        if (rows.stream().anyMatch(row -> row.productOperation() != first.productOperation())) {
            addError(errors, first, Column.PRODUCT_OPERATION, Reason.PRODUCT_ATTRIBUTES_MISMATCH);
        } else if (rows.stream().anyMatch(row -> !Objects.equals(row.productName(), first.productName()))) {
            addError(errors, first, Column.PRODUCT_NAME, Reason.PRODUCT_ATTRIBUTES_MISMATCH);
        } else if (rows.stream().anyMatch(row -> !Objects.equals(row.brandCode(), first.brandCode()))) {
            addError(errors, first, Column.BRAND_CODE, Reason.PRODUCT_ATTRIBUTES_MISMATCH);
        } else if (rows.stream().anyMatch(row -> !Objects.equals(row.categoryCode(), first.categoryCode()))) {
            addError(errors, first, Column.CATEGORY_CODE, Reason.PRODUCT_ATTRIBUTES_MISMATCH);
        }

        addDuplicateErrors(errors, rows, row -> new Variation(row.color(), row.size()),
                Column.COLOR, Reason.DUPLICATE_VARIATION);
        if (rows.stream().map(ProductImportRow::skuCode).distinct().count() > 100) {
            addError(errors, first, Column.SKU_CODE, Reason.SKU_LIMIT_EXCEEDED);
        }
    }

    private <K> void addDuplicateErrors(Map<Integer, ProductImportError> errors, List<ProductImportRow> rows,
            Function<ProductImportRow, K> key, Column column, Reason reason) {
        Map<K, List<ProductImportRow>> groups = rows.stream().collect(Collectors.groupingBy(key));
        for (List<ProductImportRow> group : groups.values()) {
            if (group.size() > 1) {
                addError(errors, group.getFirst(), column, reason);
            }
        }
    }

    private void addError(Map<Integer, ProductImportError> errors, ProductImportRow row, Column column, Reason reason) {
        ProductImportError error = new ProductImportError(row.rowNumber(), column, reason);
        errors.merge(row.rowNumber(), error,
                (current, candidate) -> ERROR_PRIORITY.compare(current, candidate) <= 0 ? current : candidate);
    }

    private record Variation(String color, String size) {
    }
}
