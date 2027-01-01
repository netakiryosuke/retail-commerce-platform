package com.netakiryosuke.productmaster.application.port;

import com.netakiryosuke.productmaster.domain.valueobject.ProductImportRow;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

public interface ProductImportParser {
    ParseResult parse(InputStream csv) throws IOException;

    record ParseResult(ParsedProductImport parsed, SyntaxFailureReason syntaxFailureReason) {
        public ParseResult {
            if ((parsed == null) == (syntaxFailureReason == null)) {
                throw new IllegalArgumentException("Invalid CSV parse result");
            }
        }

        public static ParseResult fromParsed(ParsedProductImport parsed) {
            return new ParseResult(parsed, null);
        }

        public static ParseResult fromSyntaxFailure(SyntaxFailureReason reason) {
            return new ParseResult(null, reason);
        }
    }

    enum SyntaxFailureReason {
        BYTE_LIMIT_EXCEEDED, ROW_LIMIT_EXCEEDED, INVALID_ENCODING, INVALID_HEADER, INVALID_RECORD, NO_DATA
    }

    enum RowErrorReason {
        REQUIRED, INVALID_OPERATION, INVALID_TEXT, INVALID_JAN, INVALID_PRICE, INVALID_PRICE_TYPE, INVALID_BOOLEAN
    }

    record RowError(int rowNumber, String columnName, RowErrorReason reason) {
    }

    record TypedRows(List<ProductImportRow> rows, List<RowError> errors) {
        public TypedRows {
            rows = List.copyOf(rows);
            errors = List.copyOf(errors);
            if (!rows.isEmpty() && !errors.isEmpty()) {
                throw new IllegalArgumentException("Invalid CSV typing result");
            }
        }
    }

    record ParsedProductImport(long byteSize, String sha256, int rowCount, TypedRows typedRows) {
        @Override
        public String toString() {
            return "ParsedProductImport[redacted]";
        }
    }
}
