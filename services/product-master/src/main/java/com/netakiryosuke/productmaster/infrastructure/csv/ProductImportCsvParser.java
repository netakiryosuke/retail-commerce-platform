package com.netakiryosuke.productmaster.infrastructure.csv;

import com.netakiryosuke.productmaster.infrastructure.csv.ProductImportCsvReader.ParsedCsv;
import com.netakiryosuke.productmaster.infrastructure.csv.ProductImportRowParser.TypedRows;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.stereotype.Component;

@Component
public final class ProductImportCsvParser {
    private final ProductImportCsvReader reader;
    private final ProductImportRowParser rowParser;

    public ProductImportCsvParser(ProductImportCsvReader reader, ProductImportRowParser rowParser) {
        this.reader = reader;
        this.rowParser = rowParser;
    }

    public ParsedProductImport parse(InputStream csv) throws IOException {
        ParsedCsv parsed = reader.read(csv);
        TypedRows typedRows = rowParser.parse(parsed);
        return new ParsedProductImport(parsed.byteSize(), parsed.sha256(), parsed.rows().size(), typedRows);
    }

    public record ParsedProductImport(long byteSize, String sha256, int rowCount, TypedRows typedRows) {
        @Override
        public String toString() {
            return "ParsedProductImport[redacted]";
        }
    }
}
