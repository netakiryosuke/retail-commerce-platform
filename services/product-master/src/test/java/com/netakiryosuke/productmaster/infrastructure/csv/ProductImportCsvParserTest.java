package com.netakiryosuke.productmaster.infrastructure.csv;

import com.netakiryosuke.productmaster.application.port.ProductImportParser;
import com.netakiryosuke.productmaster.application.port.ProductImportParser.ParseResult;
import com.netakiryosuke.productmaster.application.port.ProductImportParser.ParsedProductImport;
import com.netakiryosuke.productmaster.application.port.ProductImportParser.RowError;
import com.netakiryosuke.productmaster.application.port.ProductImportParser.RowErrorReason;
import com.netakiryosuke.productmaster.application.port.ProductImportParser.SyntaxFailureReason;
import com.netakiryosuke.productmaster.domain.valueobject.ProductImportOperation;
import com.netakiryosuke.productmaster.domain.valueobject.ProductImportRow;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPrice;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPriceType;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProductImportCsvParserTest {
    private static final String HEADER = "product_operation,product_code,product_name,brand_code,category_code,"
            + "sku_operation,sku_code,jan,color,size,tax_classification_code,standard_price_yen,"
            + "standard_price_type,point_earn_allowed,point_redeem_allowed";
    private static final String ROW = "CREATE,0001,商品,BRAND,CAT,CREATE,0002,,Blue,S,TAX,2000,INCLUSIVE,true,false";
    private final ProductImportParser parser =
            new ProductImportCsvParser(new ProductImportCsvReader(), new ProductImportRowParser());

    @Test
    @DisplayName("実CSVのBOM・CRLF・引用符・NULL・先頭ゼロを解釈し元バイトのメタデータを保つ")
    void parsesActualCsvWithOriginalMetadata() throws IOException, NoSuchAlgorithmException {
        // Given
        String row = "CREATE,0001,\"A,\"\"B\"\"\",BRAND,CAT,CREATE,0002,01234565,\" \",,"
                + "TAX,00002000,INCLUSIVE,true,false";
        byte[] bytes = ("\uFEFF" + HEADER + "\r\n" + row + "\r\n" + ROW.replace("0002", "0003") + "\r\n")
                .getBytes(StandardCharsets.UTF_8);
        ByteArrayInputStream stream = new ByteArrayInputStream(bytes) {
            @Override
            public void close() {
                throw new AssertionError("Parser does not own the stream");
            }
        };

        // When
        ParseResult outcome = parser.parse(stream);
        ParsedProductImport result = outcome.parsed();

        // Then
        Assertions.assertThat(outcome.syntaxFailureReason()).isNull();
        Assertions.assertThat(result.byteSize()).isEqualTo(bytes.length);
        Assertions.assertThat(result.sha256()).isEqualTo(
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        Assertions.assertThat(result.rowCount()).isEqualTo(2);
        Assertions.assertThat(result.typedRows().errors()).isEmpty();
        Assertions.assertThat(result.typedRows().rows()).containsExactly(
                new ProductImportRow(2, ProductImportOperation.CREATE, "0001", "A,\"B\"", "BRAND", "CAT",
                        ProductImportOperation.CREATE, "0002", "01234565", " ", null, "TAX",
                        new StandardPrice(2000, StandardPriceType.INCLUSIVE), true, false),
                new ProductImportRow(3, ProductImportOperation.CREATE, "0001", "商品", "BRAND", "CAT",
                        ProductImportOperation.CREATE, "0003", null, "Blue", "S", "TAX",
                        new StandardPrice(2000, StandardPriceType.INCLUSIVE), true, false));
        Assertions.assertThat(result.toString()).isEqualTo("ParsedProductImport[redacted]");
    }

    @Test
    @DisplayName("引用内改行とCcは構文ではなく型付けエラーになり論理行番号だけを返す")
    void rejectsControlCellsWithoutPartialTypedRows() throws IOException, NoSuchAlgorithmException {
        // Given
        String multiline = ROW.replace("商品", """
                "secret\r
                name
                part"\
                """).replace("2000", "-1");
        String tab = ROW.replace(",Blue,S,", ",Blue,\"secret\tvalue\",");
        String missing = ROW.replace("CREATE,0001,", "CREATE,,");
        String rejectedText = """
                name
                part\
                """;
        byte[] bytes = (HEADER + "\n" + multiline + "\n" + ROW + "\n" + tab + "\n" + missing)
                .getBytes(StandardCharsets.UTF_8);

        // When
        ParseResult outcome = parser.parse(new ByteArrayInputStream(bytes));
        ParsedProductImport result = outcome.parsed();

        // Then
        Assertions.assertThat(outcome.syntaxFailureReason()).isNull();
        Assertions.assertThat(result.byteSize()).isEqualTo(bytes.length);
        Assertions.assertThat(result.sha256()).isEqualTo(
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        Assertions.assertThat(result.rowCount()).isEqualTo(4);
        Assertions.assertThat(result.typedRows().rows()).isEmpty();
        Assertions.assertThat(result.typedRows().errors()).containsExactly(
                new RowError(2, "product_name", RowErrorReason.INVALID_TEXT),
                new RowError(4, "size", RowErrorReason.INVALID_TEXT),
                new RowError(5, "product_code", RowErrorReason.REQUIRED));
        Assertions.assertThat(result.typedRows().toString()).doesNotContain("secret", rejectedText);
        Assertions.assertThat(result.toString()).doesNotContain("secret", rejectedText);
    }

    @Test
    @DisplayName("有効行の後にCSV構文が破損した場合は型付け結果を返さず固定構文エラーとする")
    void preservesSyntaxFailureBoundary() throws IOException {
        // Given
        byte[] malformed = (HEADER + "\n" + ROW + "\n" + ROW.replace("商品", "\"unclosed-secret"))
                .getBytes(StandardCharsets.UTF_8);
        byte[] invalidEncoding = {(byte) 0xc3, (byte) 0x28};

        // When・Then
        Assertions.assertThat(parser.parse(new ByteArrayInputStream(malformed)))
                .isEqualTo(ParseResult.fromSyntaxFailure(SyntaxFailureReason.INVALID_RECORD))
                .hasToString("ParseResult[parsed=null, syntaxFailureReason=INVALID_RECORD]");
        Assertions.assertThat(parser.parse(new ByteArrayInputStream(invalidEncoding)))
                .isEqualTo(ParseResult.fromSyntaxFailure(SyntaxFailureReason.INVALID_ENCODING));
        Assertions.assertThat(parser.parse(new ByteArrayInputStream(("wrong" + HEADER + "\n" + ROW)
                .getBytes(StandardCharsets.UTF_8)))).isEqualTo(ParseResult.fromSyntaxFailure(SyntaxFailureReason.INVALID_HEADER));
        Assertions.assertThat(parser.parse(new ByteArrayInputStream(HEADER.getBytes(StandardCharsets.UTF_8))))
                .isEqualTo(ParseResult.fromSyntaxFailure(SyntaxFailureReason.NO_DATA));
        Assertions.assertThat(parser.parse(new ByteArrayInputStream((HEADER + "\n" + (ROW + "\n").repeat(1001))
                .getBytes(StandardCharsets.UTF_8)))).isEqualTo(ParseResult.fromSyntaxFailure(SyntaxFailureReason.ROW_LIMIT_EXCEEDED));
    }

    @Test
    @DisplayName("解析済み結果と構文失敗を同時にも両方なしにも構築できない")
    void rejectsInconsistentParseResult() throws IOException {
        // Given
        ParsedProductImport parsed = parser.parse(new ByteArrayInputStream((HEADER + "\n" + ROW)
                .getBytes(StandardCharsets.UTF_8))).parsed();

        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new ParseResult(null, null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                new ParseResult(parsed, SyntaxFailureReason.INVALID_RECORD));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> ParseResult.fromParsed(null));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> ParseResult.fromSyntaxFailure(null));
        Assertions.assertThat(ParseResult.fromSyntaxFailure(SyntaxFailureReason.INVALID_RECORD).parsed()).isNull();
        Assertions.assertThat(ParseResult.fromParsed(parsed).syntaxFailureReason()).isNull();
    }

    @Test
    @DisplayName("ファイル上限超過と読取障害を既存の安全な失敗として伝播しストリームを閉じない")
    void preservesBoundedReadAndSafeFailure() throws IOException {
        // Given
        int maxBytes = 2 * 1024 * 1024;
        ByteArrayInputStream oversized = new ByteArrayInputStream(new byte[maxBytes + 2]) {
            @Override
            public void close() {
                throw new AssertionError("Parser does not own the stream");
            }
        };
        InputStream unreadable = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("private diagnostic");
            }

            @Override
            public void close() {
                throw new AssertionError("Parser does not own the stream");
            }
        };

        // When・Then
        Assertions.assertThat(parser.parse(oversized))
                .isEqualTo(ParseResult.fromSyntaxFailure(SyntaxFailureReason.BYTE_LIMIT_EXCEEDED));
        Assertions.assertThat(oversized.available()).isEqualTo(1);
        Assertions.assertThatExceptionOfType(IOException.class)
                .isThrownBy(() -> parser.parse(unreadable))
                .withMessage("CSV stream could not be read");
    }
}
