package com.netakiryosuke.productmaster.infrastructure.csv;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public final class ProductImportCsvReader {
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_DATA_ROWS = 1000;
    private static final List<String> HEADER = List.of(
            "product_operation", "product_code", "product_name", "brand_code", "category_code",
            "sku_operation", "sku_code", "jan", "color", "size", "tax_classification_code",
            "standard_price_yen", "standard_price_type", "point_earn_allowed", "point_redeem_allowed");

    public ParsedCsv read(InputStream csv) throws IOException {
        byte[] bytes;
        try {
            bytes = csv.readNBytes(MAX_BYTES + 1);
        } catch (IOException exception) {
            throw new IOException("CSV stream could not be read");
        }
        if (bytes.length > MAX_BYTES) {
            throw new CsvReadException(Reason.BYTE_LIMIT_EXCEEDED);
        }
        String text = decode(bytes);
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        List<List<String>> records = parse(text);
        List<RawRow> rows = new ArrayList<>();
        for (int index = 1; index < records.size(); index++) {
            rows.add(new RawRow(index + 1, records.get(index)));
        }
        return new ParsedCsv(bytes.length, sha256(bytes), rows);
    }

    private String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException exception) {
            throw new CsvReadException(Reason.INVALID_ENCODING);
        }
    }

    private List<List<String>> parse(String text) {
        List<List<String>> records = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        FieldState state = FieldState.START;
        for (int index = 0; index < text.length(); index++) {
            char symbol = text.charAt(index);
            if (state == FieldState.QUOTED) {
                if (symbol == '"') {
                    state = FieldState.AFTER_QUOTE;
                } else {
                    field.append(symbol);
                }
            } else if (symbol == '"') {
                if (state == FieldState.AFTER_QUOTE) {
                    field.append(symbol);
                } else if (state != FieldState.START) {
                    throw new CsvReadException(Reason.INVALID_RECORD);
                }
                state = FieldState.QUOTED;
            } else if (symbol == ',') {
                addField(fields, field);
                state = FieldState.START;
            } else if (symbol == '\r' || symbol == '\n') {
                if (symbol == '\r') {
                    if (index + 1 >= text.length() || text.charAt(index + 1) != '\n') {
                        throw new CsvReadException(Reason.INVALID_RECORD);
                    }
                    index++;
                }
                addField(fields, field);
                addRecord(records, fields);
                state = FieldState.START;
            } else {
                if (state == FieldState.AFTER_QUOTE) {
                    throw new CsvReadException(Reason.INVALID_RECORD);
                }
                field.append(symbol);
                state = FieldState.UNQUOTED;
            }
        }
        if (state == FieldState.QUOTED) {
            throw new CsvReadException(Reason.INVALID_RECORD);
        }
        if (state != FieldState.START || !fields.isEmpty()) {
            addField(fields, field);
            addRecord(records, fields);
        }
        if (records.size() <= 1) {
            throw new CsvReadException(Reason.NO_DATA);
        }
        return records;
    }

    private void addField(List<String> fields, StringBuilder field) {
        if (fields.size() == HEADER.size()) {
            throw new CsvReadException(Reason.INVALID_RECORD);
        }
        fields.add(field.toString());
        field.setLength(0);
    }

    private void addRecord(List<List<String>> records, List<String> fields) {
        if (records.isEmpty() && !fields.equals(HEADER)) {
            throw new CsvReadException(Reason.INVALID_HEADER);
        }
        if (fields.size() != HEADER.size()) {
            throw new CsvReadException(Reason.INVALID_RECORD);
        }
        if (records.size() > MAX_DATA_ROWS) {
            throw new CsvReadException(Reason.ROW_LIMIT_EXCEEDED);
        }
        records.add(List.copyOf(fields));
        fields.clear();
    }

    private String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private enum FieldState {
        START, UNQUOTED, QUOTED, AFTER_QUOTE
    }

    public enum Reason {
        BYTE_LIMIT_EXCEEDED, ROW_LIMIT_EXCEEDED, INVALID_ENCODING, INVALID_HEADER, INVALID_RECORD, NO_DATA
    }

    public static final class CsvReadException extends IllegalArgumentException {
        private final Reason reason;

        private CsvReadException(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    public record ParsedCsv(long byteSize, String sha256, List<RawRow> rows) {
        public ParsedCsv {
            rows = List.copyOf(rows);
        }

        @Override
        public String toString() {
            return "ParsedCsv[redacted]";
        }
    }

    public record RawRow(int rowNumber, List<String> cells) {
        public RawRow {
            cells = List.copyOf(cells);
        }

        @Override
        public String toString() {
            return "RawRow[redacted]";
        }
    }
}
