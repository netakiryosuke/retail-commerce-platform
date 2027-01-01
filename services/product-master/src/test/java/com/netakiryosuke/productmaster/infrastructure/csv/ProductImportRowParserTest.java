package com.netakiryosuke.productmaster.infrastructure.csv;

import com.netakiryosuke.productmaster.application.port.ProductImportParser.RowError;
import com.netakiryosuke.productmaster.application.port.ProductImportParser.RowErrorReason;
import com.netakiryosuke.productmaster.application.port.ProductImportParser.TypedRows;
import com.netakiryosuke.productmaster.domain.valueobject.ProductImportOperation;
import com.netakiryosuke.productmaster.domain.valueobject.ProductImportRow;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPrice;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPriceType;
import com.netakiryosuke.productmaster.infrastructure.csv.ProductImportCsvReader.ParsedCsv;
import com.netakiryosuke.productmaster.infrastructure.csv.ProductImportCsvReader.RawRow;
import java.util.ArrayList;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProductImportRowParserTest {
    private final ProductImportRowParser parser = new ProductImportRowParser();

    @Test
    @DisplayName("全15列の型付けと任意空欄を解釈し有効な文字列はそのまま保持する")
    void parsesTypedRowsWithoutNormalizingText() {
        // Given
        List<String> first = cells();
        first.set(1, "0001");
        first.set(2, " 𠮷é\u200D ");
        first.set(7, "01234565");
        first.set(8, " ");
        first.set(9, "");
        first.set(11, "00002000");
        List<String> second = cells();
        second.set(0, "UPDATE");
        second.set(5, "UPDATE");
        second.set(7, "");
        second.set(8, "");
        second.set(9, "Ｍ");
        second.set(11, "000" + StandardPrice.MAX_YEN);
        second.set(12, "EXCLUSIVE");
        second.set(13, "false");

        // When
        TypedRows typed = parser.parse(csv(new RawRow(2, first), new RawRow(3, second)));

        // Then
        Assertions.assertThat(typed.errors()).isEmpty();
        Assertions.assertThat(typed.rows()).containsExactly(
                new ProductImportRow(2, ProductImportOperation.CREATE, "0001", " 𠮷é\u200D ", "B", "C",
                        ProductImportOperation.CREATE, "S", "01234565", " ", null, "T",
                        new StandardPrice(2000, StandardPriceType.INCLUSIVE), true, false),
                new ProductImportRow(3, ProductImportOperation.UPDATE, "P", "Name", "B", "C",
                        ProductImportOperation.UPDATE, "S", null, null, "Ｍ", "T",
                        new StandardPrice(StandardPrice.MAX_YEN, StandardPriceType.EXCLUSIVE), false, false));
        Assertions.assertThat(typed.toString()).doesNotContain("0001", "01234565", "𠮷");
        Assertions.assertThatThrownBy(typed.rows()::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("固定列順の最初の不正だけを行ごとに返し1行でも不正なら型付き行を返さない")
    void reportsOnlyFirstFailurePerRowAndNoPartialRows() {
        // Given
        List<String> first = cells();
        first.set(0, "invalid-secret-operation");
        first.set(1, "");
        List<String> second = cells();
        second.set(1, "");
        second.set(2, "\u0080");
        List<String> third = cells();
        third.set(11, "+1");
        third.set(12, "");
        List<String> fourth = cells();
        fourth.set(13, "TRUE");
        fourth.set(14, "");

        // When
        TypedRows typed = parser.parse(csv(new RawRow(2, cells()), new RawRow(3, first),
                new RawRow(4, second), new RawRow(5, third), new RawRow(6, fourth)));

        // Then
        Assertions.assertThat(typed.rows()).isEmpty();
        Assertions.assertThat(typed.errors()).containsExactly(
                new RowError(3, "product_operation", RowErrorReason.INVALID_OPERATION),
                new RowError(4, "product_code", RowErrorReason.REQUIRED),
                new RowError(5, "standard_price_yen", RowErrorReason.INVALID_PRICE),
                new RowError(6, "point_earn_allowed", RowErrorReason.INVALID_BOOLEAN));
        Assertions.assertThat(typed.toString()).doesNotContain("invalid-secret-operation", "+1", "TRUE");
        Assertions.assertThatThrownBy(typed.errors()::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("必須列の空セルは各列の型エラーより先にREQUIREDとなる")
    void reportsRequiredColumns() {
        // Given
        int[] indexes = {0, 1, 2, 3, 4, 5, 6, 10, 11, 12, 13, 14};
        List<String> names = List.of("product_operation", "product_code", "product_name", "brand_code",
                "category_code", "sku_operation", "sku_code", "tax_classification_code",
                "standard_price_yen", "standard_price_type", "point_earn_allowed", "point_redeem_allowed");

        // When・Then
        for (int index = 0; index < indexes.length; index++) {
            Assertions.assertThat(parser.parse(csv(changed(indexes[index], ""))).errors())
                    .containsExactly(new RowError(2, names.get(index), RowErrorReason.REQUIRED));
        }
    }

    @Test
    @DisplayName("共通文字制約のコードポイント上限とCc・非空白規則をそのまま適用する")
    void validatesSharedTextConstraints() {
        // Given
        String code = "𠮷".repeat(64);
        String name = "𠮷".repeat(200);
        List<String> maximum = cells();
        maximum.set(1, code);
        maximum.set(2, name);
        maximum.set(8, code);

        // When・Then
        Assertions.assertThat(parser.parse(csv(new RawRow(2, maximum))).rows()).hasSize(1);
        Assertions.assertThat(parser.parse(csv(changed(1, code + "x"))).errors())
                .containsExactly(new RowError(2, "product_code", RowErrorReason.INVALID_TEXT));
        Assertions.assertThat(parser.parse(csv(changed(2, name + "x"))).errors())
                .containsExactly(new RowError(2, "product_name", RowErrorReason.INVALID_TEXT));
        Assertions.assertThat(parser.parse(csv(changed(3, " "))).errors())
                .containsExactly(new RowError(2, "brand_code", RowErrorReason.INVALID_TEXT));
        Assertions.assertThat(parser.parse(csv(changed(8, code + "x"))).errors())
                .containsExactly(new RowError(2, "color", RowErrorReason.INVALID_TEXT));
        for (int codePoint = 0; codePoint <= 0x9f; codePoint++) {
            if (Character.getType(codePoint) == Character.CONTROL) {
                String invalid = "x" + Character.toString(codePoint);
                Assertions.assertThat(parser.parse(csv(changed(9, invalid))).errors())
                        .containsExactly(new RowError(2, "size", RowErrorReason.INVALID_TEXT));
            }
        }
        Assertions.assertThat(parser.parse(csv(changed(2, "x\uD800"))).errors())
                .containsExactly(new RowError(2, "product_name", RowErrorReason.INVALID_TEXT));
    }

    @Test
    @DisplayName("JANはASCIIの8桁または13桁と既存チェックディジット規則だけを許可する")
    void validatesJan() {
        // Given
        List<String> invalid = List.of("01234566", "4006381333932", "123", "０1234565", " 01234565");

        // When・Then
        Assertions.assertThat(parser.parse(csv(changed(7, "4006381333931"))).rows().getFirst().jan())
                .isEqualTo("4006381333931");
        for (String value : invalid) {
            Assertions.assertThat(parser.parse(csv(changed(7, value))).errors())
                    .containsExactly(new RowError(2, "jan", RowErrorReason.INVALID_JAN));
        }
    }

    @Test
    @DisplayName("価格は符号なしASCII十進整数のみで先頭ゼロと上限を許容し超過等を拒否する")
    void validatesPriceWithoutNumericNormalizationOfCodes() {
        // Given
        List<String> invalid = List.of("-1", "+1", "1.0", "1e3", "1,000", "１", " 1", "1 ",
                Long.toString(StandardPrice.MAX_YEN + 1), "9".repeat(1000));

        // When・Then
        Assertions.assertThat(parser.parse(csv(changed(11, "0".repeat(1000)))).rows().getFirst().standardPrice().yen())
                .isZero();
        Assertions.assertThat(parser.parse(csv(changed(11, "0".repeat(1000) + StandardPrice.MAX_YEN)))
                .rows().getFirst().standardPrice().yen()).isEqualTo(StandardPrice.MAX_YEN);
        for (String value : invalid) {
            Assertions.assertThat(parser.parse(csv(changed(11, value))).errors())
                    .containsExactly(new RowError(2, "standard_price_yen", RowErrorReason.INVALID_PRICE));
        }
        Assertions.assertThat(parser.parse(csv(changed(12, "inclusive"))).errors())
                .containsExactly(new RowError(2, "standard_price_type", RowErrorReason.INVALID_PRICE_TYPE));
        Assertions.assertThat(parser.parse(csv(changed(14, "1"))).errors())
                .containsExactly(new RowError(2, "point_redeem_allowed", RowErrorReason.INVALID_BOOLEAN));
        Assertions.assertThat(parser.parse(csv(changed(5, "create"))).errors())
                .containsExactly(new RowError(2, "sku_operation", RowErrorReason.INVALID_OPERATION));
    }

    private List<String> cells() {
        return new ArrayList<>(List.of("CREATE", "P", "Name", "B", "C", "CREATE", "S", "",
                "", "", "T", "100", "INCLUSIVE", "true", "false"));
    }

    private RawRow changed(int index, String value) {
        List<String> cells = cells();
        cells.set(index, value);
        return new RawRow(2, cells);
    }

    private ParsedCsv csv(RawRow... rows) {
        return new ParsedCsv(1, "0".repeat(64), List.of(rows));
    }
}
