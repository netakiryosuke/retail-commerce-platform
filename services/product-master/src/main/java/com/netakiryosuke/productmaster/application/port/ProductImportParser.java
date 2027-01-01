package com.netakiryosuke.productmaster.application.port;

import com.netakiryosuke.productmaster.domain.valueobject.ProductImportRow;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

public interface ProductImportParser {
    ParsedProductImport parse(InputStream csv) throws IOException;

    final class CsvReadException extends IllegalArgumentException {
        private final Reason reason;

        public CsvReadException(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }

        public enum Reason {
            BYTE_LIMIT_EXCEEDED, ROW_LIMIT_EXCEEDED, INVALID_ENCODING, INVALID_HEADER, INVALID_RECORD, NO_DATA
        }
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
