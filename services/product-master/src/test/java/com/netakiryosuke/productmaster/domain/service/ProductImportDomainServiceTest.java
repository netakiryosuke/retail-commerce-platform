package com.netakiryosuke.productmaster.domain.service;

import com.netakiryosuke.productmaster.domain.valueobject.ProductImportError;
import com.netakiryosuke.productmaster.domain.valueobject.ProductImportError.Column;
import com.netakiryosuke.productmaster.domain.valueobject.ProductImportError.Reason;
import com.netakiryosuke.productmaster.domain.valueobject.ProductImportOperation;
import com.netakiryosuke.productmaster.domain.valueobject.ProductImportRow;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPrice;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPriceType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProductImportDomainServiceTest {
    private final ProductImportDomainService service = new ProductImportDomainService();

    @Test
    @DisplayName("正常な複数商品・追加更新・異なる色サイズ組はエラーなし")
    void acceptsIndependentProductsAndVariations() {
        // Given
        List<ProductImportRow> rows = List.of(
                row(2, "P", "S1", null, null, null),
                row(3, "P", "S2", "01234565", null, "L"),
                row(4, "P", "S3", null, " ", null),
                row(5, " Q ", "S4", null, null, null),
                row(6, "Q", "S5", "4901234567894", null, null),
                attributes(7, ProductImportOperation.UPDATE, "N", "B", "C", ProductImportOperation.UPDATE),
                attributes(8, ProductImportOperation.UPDATE, "N", "B", "C", ProductImportOperation.CREATE));

        // When・Then
        Assertions.assertThat(service.validateFileRows(rows)).isEmpty();
    }

    @Test
    @DisplayName("商品属性の異なる各列を固定順で最小論理行に報告する")
    void reportsEachProductAttributeColumn() {
        // Given
        ProductImportRow first = attributes(2, ProductImportOperation.CREATE, "N", "B", "C",
                ProductImportOperation.CREATE);

        // When・Then
        Assertions.assertThat(service.validateFileRows(List.of(first,
                attributes(3, ProductImportOperation.UPDATE, "Other", "Other", "Other", ProductImportOperation.CREATE))))
                .containsExactly(error(2, Column.PRODUCT_OPERATION, Reason.PRODUCT_ATTRIBUTES_MISMATCH));
        Assertions.assertThat(service.validateFileRows(List.of(first,
                attributes(3, ProductImportOperation.CREATE, "N ", "Other", "Other", ProductImportOperation.CREATE))))
                .containsExactly(error(2, Column.PRODUCT_NAME, Reason.PRODUCT_ATTRIBUTES_MISMATCH));
        Assertions.assertThat(service.validateFileRows(List.of(first,
                attributes(3, ProductImportOperation.CREATE, "N", "b", "Other", ProductImportOperation.CREATE))))
                .containsExactly(error(2, Column.BRAND_CODE, Reason.PRODUCT_ATTRIBUTES_MISMATCH));
        Assertions.assertThat(service.validateFileRows(List.of(first,
                attributes(3, ProductImportOperation.CREATE, "N", "B", "Ｃ", ProductImportOperation.CREATE))))
                .containsExactly(error(2, Column.CATEGORY_CODE, Reason.PRODUCT_ATTRIBUTES_MISMATCH));
    }

    @Test
    @DisplayName("商品CREATEとSKU UPDATEの矛盾は商品コードが異なっても各当該行で拒否")
    void rejectsInvalidOperationCombination() {
        // Given
        ProductImportRow invalid = attributes(3, ProductImportOperation.CREATE, "N", "B", "C",
                ProductImportOperation.UPDATE);

        // When・Then
        Assertions.assertThat(service.validateFileRows(List.of(invalid)))
                .containsExactly(error(3, Column.SKU_OPERATION, Reason.INVALID_OPERATION_COMBINATION));
    }

    @Test
    @DisplayName("SKUコードと非NULL JANの重複は商品をまたいでも各グループの最小行で拒否")
    void rejectsGlobalSkuAndJanDuplicates() {
        // Given
        List<ProductImportRow> rows = List.of(
                row(6, "Q", "shared-sku", null, null, "M"),
                row(7, "R", "S7", "01234565", null, null),
                row(2, "P", "shared-sku", null, null, null),
                row(5, "S", "shared-sku", null, null, null),
                row(4, "Q", "S4", "01234565", null, "L"),
                row(3, "P", "S3", null, null, "L"));

        // When・Then
        Assertions.assertThat(service.validateFileRows(rows)).containsExactly(
                error(2, Column.SKU_CODE, Reason.DUPLICATE_SKU_CODE),
                error(4, Column.JAN, Reason.DUPLICATE_JAN));
    }

    @Test
    @DisplayName("NULL同値を含む色サイズの複合重複を商品単位・color列で拒否")
    void rejectsExactVariationDuplicates() {
        // Given
        List<ProductImportRow> rows = List.of(
                row(2, "P", "S2", null, null, null),
                row(3, "Q", "S3", null, null, null),
                row(4, "P", "S4", null, "Red", null),
                row(5, "Q", "S5", null, null, null),
                row(6, "P", "S6", null, null, null),
                row(7, "P", "S7", null, "Red", null),
                row(8, "P", "S8", null, "Red", "M"));

        // When・Then
        Assertions.assertThat(service.validateFileRows(rows)).containsExactly(
                error(2, Column.COLOR, Reason.DUPLICATE_VARIATION),
                error(3, Column.COLOR, Reason.DUPLICATE_VARIATION),
                error(4, Column.COLOR, Reason.DUPLICATE_VARIATION));
    }

    @Test
    @DisplayName("商品・SKU・色サイズをtrim、大小・全半角・Unicode正規化しない")
    void preservesExactTextEquality() {
        // Given
        List<ProductImportRow> rows = List.of(
                row(2, "P", "x", null, "red", "M"),
                row(3, "P", "X", null, "Red", "M"),
                row(4, "P", "ｘ", null, "red ", "M"),
                row(5, "P", " x", null, "ｒｅｄ", "M"),
                row(6, "P", "e\u0301", null, "é", "M"),
                row(7, "P", "é", null, "e\u0301", "M"),
                row(8, "p", "x ", null, "red", "M"),
                row(9, " P", "S9", null, "red", "M"),
                row(10, "Ｐ", "S10", null, "red", "M"),
                row(11, "P", "S11", null, "red", "Ｍ"));

        // When・Then
        Assertions.assertThat(service.validateFileRows(rows)).isEmpty();
    }

    @Test
    @DisplayName("100SKUまで許容し101SKU以上は最小論理行で拒否する")
    void rejectsOnlyProductExceedingSkuLimit() {
        // Given
        List<ProductImportRow> hundred = productRows(100);
        List<ProductImportRow> rows = new ArrayList<>(productRows(101));
        rows.add(row(103, "Q", "Q1", null, null, null));
        Collections.reverse(rows);

        // When・Then
        Assertions.assertThat(service.validateFileRows(hundred)).isEmpty();
        Assertions.assertThat(service.validateFileRows(rows))
                .containsExactly(error(2, Column.SKU_CODE, Reason.SKU_LIMIT_EXCEEDED));
    }

    @Test
    @DisplayName("同一論理行に重なる競合は列順を優先し同列では固定理由順で決定する")
    void choosesOneErrorPerRepresentativeRow() {
        // Given
        List<ProductImportRow> rows = new ArrayList<>(productRows(101));
        rows.add(row(103, "Q", "S2", "01234565", null, null));
        rows.add(row(104, "R", "Q2", "01234565", null, null));
        rows.add(row(105, "Q", "Q3", null, null, null));
        rows.add(row(106, "R", "R3", null, null, null));
        Collections.reverse(rows);

        // When・Then
        Assertions.assertThat(service.validateFileRows(rows)).containsExactly(
                error(2, Column.SKU_CODE, Reason.DUPLICATE_SKU_CODE),
                error(103, Column.JAN, Reason.DUPLICATE_JAN),
                error(104, Column.COLOR, Reason.DUPLICATE_VARIATION));
    }

    @Test
    @DisplayName("属性の競合と行内操作の矛盾が重なる場合は列順を優先し原値を露出しない")
    void suppressesLaterErrorAndRedactsValues() {
        // Given
        ProductImportRow first = attributes(2, ProductImportOperation.CREATE, "sensitive-value", "B", "C",
                ProductImportOperation.UPDATE);
        ProductImportRow second = attributes(3, ProductImportOperation.UPDATE, "other-sensitive-value", "B", "C",
                ProductImportOperation.UPDATE);

        // When
        List<ProductImportError> errors = service.validateFileRows(List.of(second, first));

        // Then
        Assertions.assertThat(errors)
                .containsExactly(error(2, Column.PRODUCT_OPERATION, Reason.PRODUCT_ATTRIBUTES_MISMATCH));
        Assertions.assertThat(errors.getFirst().columnName()).isEqualTo("product_operation");
        Assertions.assertThat(errors.toString()).doesNotContain("sensitive-value", "other-sensitive-value");
        Assertions.assertThatThrownBy(errors::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("型付き行一覧が空または行番号重複の場合に不完全な検証を成功扱いしない")
    void rejectsMalformedTypedRows() {
        // Given
        ProductImportRow first = row(2, "P", "S1", null, null, null);
        ProductImportRow duplicateNumber = row(2, "Q", "S2", null, null, null);

        // When・Then
        Assertions.assertThatThrownBy(() -> service.validateFileRows(List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid typed CSV rows");
        Assertions.assertThatThrownBy(() -> service.validateFileRows(List.of(first, duplicateNumber)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid typed CSV rows");
    }

    private List<ProductImportRow> productRows(int count) {
        return IntStream.range(2, count + 2)
                .mapToObj(number -> row(number, "P", "S" + number, null, null, "size" + number)).toList();
    }

    private ProductImportRow row(int number, String productCode, String skuCode, String jan, String color, String size) {
        return new ProductImportRow(number, ProductImportOperation.CREATE, productCode, "N", "B", "C",
                ProductImportOperation.CREATE, skuCode, jan, color, size, "T",
                new StandardPrice(0, StandardPriceType.INCLUSIVE), true, false);
    }

    private ProductImportRow attributes(int number, ProductImportOperation productOperation, String name,
            String brand, String category, ProductImportOperation skuOperation) {
        return new ProductImportRow(number, productOperation, "A", name, brand, category,
                skuOperation, "AS" + number, null, null, "size" + number, "T",
                new StandardPrice(0, StandardPriceType.INCLUSIVE), true, false);
    }

    private ProductImportError error(int number, Column column, Reason reason) {
        return new ProductImportError(number, column, reason);
    }
}
