package com.netakiryosuke.productmaster.infrastructure.csv;

import com.netakiryosuke.productmaster.application.port.ProductImportParser.CsvReadException;
import com.netakiryosuke.productmaster.application.port.ProductImportParser.CsvReadException.Reason;
import com.netakiryosuke.productmaster.infrastructure.csv.ProductImportCsvReader.ParsedCsv;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProductImportCsvReaderTest {
    private static final String HEADER = "product_operation,product_code,product_name,brand_code,category_code,"
            + "sku_operation,sku_code,jan,color,size,tax_classification_code,standard_price_yen,"
            + "standard_price_type,point_earn_allowed,point_redeem_allowed";
    private static final String ROW = "CREATE,0001,商品,BRAND,CAT,CREATE,0002,,Blue,S,TAX,2000,INCLUSIVE,true,false";
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private final ProductImportCsvReader reader = new ProductImportCsvReader();

    @Test
    @DisplayName("先頭BOMとCRLFを許容し元バイトのサイズ・SHA-256を保持する")
    void readsBomAndHashesOriginalBytes() throws IOException, NoSuchAlgorithmException {
        // Given
        byte[] bytes = ("\uFEFF" + HEADER + "\r\n" + ROW + "\r\n").getBytes(StandardCharsets.UTF_8);

        // When
        ParsedCsv parsed = reader.read(new ByteArrayInputStream(bytes));

        // Then
        Assertions.assertThat(parsed.byteSize()).isEqualTo(bytes.length);
        Assertions.assertThat(parsed.sha256()).isEqualTo(
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        Assertions.assertThat(parsed.rows()).hasSize(1);
        Assertions.assertThat(parsed.rows().getFirst().rowNumber()).isEqualTo(2);
        Assertions.assertThat(parsed.rows().getFirst().cells()).containsExactly("CREATE", "0001", "商品",
                "BRAND", "CAT", "CREATE", "0002", "", "Blue", "S", "TAX", "2000", "INCLUSIVE", "true", "false");
    }

    @Test
    @DisplayName("引用符内のカンマ・二重引用符・CRLFとLFをセル値として保持し論理行を数える")
    void preservesQuotedCellValues() throws IOException {
        // Given
        String row = """
                CREATE,0001,"A,""B""\r
                C
                D",BRAND,CAT,CREATE,0002,," ",,TAX,2000,INCLUSIVE,true,false\
                """;

        // When
        ParsedCsv parsed = reader.read(stream(HEADER + "\n" + row + "\n" + ROW));

        // Then
        Assertions.assertThat(parsed.rows()).hasSize(2);
        Assertions.assertThat(parsed.rows().getFirst().rowNumber()).isEqualTo(2);
        Assertions.assertThat(parsed.rows().get(1).rowNumber()).isEqualTo(3);
        Assertions.assertThat(parsed.rows().getFirst().cells().get(2)).isEqualTo("""
                A,"B"\r
                C
                D\
                """);
        Assertions.assertThat(parsed.rows().getFirst().cells().get(8)).isEqualTo(" ");
        Assertions.assertThat(parsed.rows().getFirst().cells().get(9)).isEmpty();
        Assertions.assertThat(parsed.toString()).isEqualTo("ParsedCsv[redacted]");
        Assertions.assertThat(parsed.rows().getFirst().toString()).isEqualTo("RawRow[redacted]");
    }

    @Test
    @DisplayName("セルの空白・BOM・制御文字・Unicode表記を構文解析で勝手に正規化しない")
    void preservesRawBusinessValuesForLaterValidation() throws IOException {
        // Given
        String row = "CREATE, 0001 ,=商品,BRAND,CAT,CREATE,0002,,\uFEFFe\u0301,\t\u0000,"
                + "TAX,2000,INCLUSIVE,true,false";

        // When
        ParsedCsv parsed = reader.read(stream(HEADER + "\n" + row));

        // Then
        List<String> cells = parsed.rows().getFirst().cells();
        Assertions.assertThat(cells.get(1)).isEqualTo(" 0001 ");
        Assertions.assertThat(cells.get(2)).isEqualTo("=商品");
        Assertions.assertThat(cells.get(8)).isEqualTo("\uFEFFe\u0301");
        Assertions.assertThat(cells.get(9)).isEqualTo("\t\u0000");
        Assertions.assertThatThrownBy(() -> cells.set(8, "changed"))
                .isInstanceOf(UnsupportedOperationException.class);
        Assertions.assertThatThrownBy(() -> parsed.rows().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("不正UTF-8・固定ヘッダ不一致・空ファイルを値非公開で拒否する")
    void rejectsInvalidEncodingHeaderAndMissingRows() {
        // Given
        byte[] invalidUtf8 = {(byte) 0xC3, (byte) 0x28};

        // When・Then
        Assertions.assertThatExceptionOfType(CsvReadException.class)
                .isThrownBy(() -> reader.read(new ByteArrayInputStream(invalidUtf8)))
                .satisfies(exception -> Assertions.assertThat(exception.reason()).isEqualTo(Reason.INVALID_ENCODING));
        assertRejected("wrong" + HEADER + "\n" + ROW, Reason.INVALID_HEADER);
        assertRejected(HEADER.replace("product_code", "product_name") + "\n" + ROW, Reason.INVALID_HEADER);
        assertRejected("", Reason.NO_DATA);
        assertRejected(HEADER + "\n", Reason.NO_DATA);
    }

    @Test
    @DisplayName("引用符破損・bare CR・余分な空行および列数不一致を拒否する")
    void rejectsMalformedRecords() {
        // Given
        String header = HEADER + "\n";

        // When・Then
        assertRejected(header + ROW.replace("商品", "\"未閉鎖"), Reason.INVALID_RECORD);
        assertRejected(header + ROW.replace("商品", "商\"品"), Reason.INVALID_RECORD);
        assertRejected(header + ROW.replace("商品", "\"商品\"x"), Reason.INVALID_RECORD);
        assertRejected(HEADER + "\r" + ROW, Reason.INVALID_RECORD);
        assertRejected(header + ROW + "\n\n", Reason.INVALID_RECORD);
        assertRejected(header + ROW + ",extra", Reason.INVALID_RECORD);
        assertRejected(header + ROW.substring(0, ROW.lastIndexOf(',')), Reason.INVALID_RECORD);
    }

    @Test
    @DisplayName("2MiBちょうどを許容し超過は最初の1byteで中断、呼出元ストリームを閉じない")
    void enforcesByteLimitWithoutOwningStream() throws IOException {
        // Given
        String base = HEADER + "\n" + ROW;
        int remaining = MAX_BYTES - base.getBytes(StandardCharsets.UTF_8).length;
        byte[] exact = (base.replace("商品", "商品" + "x".repeat(remaining))).getBytes(StandardCharsets.UTF_8);
        ByteArrayInputStream withinLimit = new ByteArrayInputStream(exact) {
            @Override
            public void close() {
                throw new AssertionError("Caller owns stream");
            }
        };
        ByteArrayInputStream tooLarge = new ByteArrayInputStream(new byte[MAX_BYTES + 2]) {
            @Override
            public void close() {
                throw new AssertionError("Caller owns stream");
            }
        };

        // When
        ParsedCsv parsed = reader.read(withinLimit);

        // Then
        Assertions.assertThat(parsed.byteSize()).isEqualTo(MAX_BYTES);
        Assertions.assertThatExceptionOfType(CsvReadException.class)
                .isThrownBy(() -> reader.read(tooLarge))
                .satisfies(exception -> Assertions.assertThat(exception.reason()).isEqualTo(Reason.BYTE_LIMIT_EXCEEDED));
        Assertions.assertThat(tooLarge.available()).isEqualTo(1);
    }

    @Test
    @DisplayName("ヘッダ除外の論理データ1000行を許容し1001行を拒否する")
    void enforcesLogicalRowLimit() throws IOException {
        // Given
        String maximum = HEADER + "\n" + (ROW + "\n").repeat(1000);

        // When
        ParsedCsv parsed = reader.read(stream(maximum));

        // Then
        Assertions.assertThat(parsed.rows()).hasSize(1000);
        Assertions.assertThat(parsed.rows().getLast().rowNumber()).isEqualTo(1001);
        assertRejected(maximum + ROW, Reason.ROW_LIMIT_EXCEEDED);
    }

    @Test
    @DisplayName("入力ストリーム障害の原情報を外へ出さず呼出元の所有権を維持する")
    void masksStreamFailure() {
        // Given
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("Untrusted stream diagnostic");
            }

            @Override
            public void close() {
                throw new AssertionError("Caller owns stream");
            }
        };

        // When・Then
        Assertions.assertThatExceptionOfType(IOException.class)
                .isThrownBy(() -> reader.read(broken))
                .withMessage("CSV stream could not be read")
                .withNoCause();
    }

    private ByteArrayInputStream stream(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    private void assertRejected(String text, Reason reason) {
        Assertions.assertThatExceptionOfType(CsvReadException.class)
                .isThrownBy(() -> reader.read(stream(text)))
                .satisfies(exception -> {
                    Assertions.assertThat(exception.reason()).isEqualTo(reason);
                    Assertions.assertThat(exception.getMessage()).isEqualTo(reason.name());
                });
    }
}
