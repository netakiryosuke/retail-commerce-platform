package com.netakiryosuke.productmaster.infrastructure.csv;

import com.netakiryosuke.productmaster.application.port.ProductImportParser;
import com.netakiryosuke.productmaster.infrastructure.csv.ProductImportCsvReader.CsvReadException;
import com.netakiryosuke.productmaster.infrastructure.csv.ProductImportCsvReader.ParsedCsv;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.stereotype.Component;

@Component
public final class ProductImportCsvParser implements ProductImportParser {
    private final ProductImportCsvReader reader;
    private final ProductImportRowParser rowParser;

    public ProductImportCsvParser(ProductImportCsvReader reader, ProductImportRowParser rowParser) {
        this.reader = reader;
        this.rowParser = rowParser;
    }

    @Override
    public ParseResult parse(InputStream csv) throws IOException {
        ParsedCsv parsed;
        try {
            parsed = reader.read(csv);
        } catch (CsvReadException exception) {
            return ParseResult.fromSyntaxFailure(switch (exception.reason()) {
                case BYTE_LIMIT_EXCEEDED -> SyntaxFailureReason.BYTE_LIMIT_EXCEEDED;
                case ROW_LIMIT_EXCEEDED -> SyntaxFailureReason.ROW_LIMIT_EXCEEDED;
                case INVALID_ENCODING -> SyntaxFailureReason.INVALID_ENCODING;
                case INVALID_HEADER -> SyntaxFailureReason.INVALID_HEADER;
                case INVALID_RECORD -> SyntaxFailureReason.INVALID_RECORD;
                case NO_DATA -> SyntaxFailureReason.NO_DATA;
            });
        }
        TypedRows typedRows = rowParser.parse(parsed);
        return ParseResult.fromParsed(new ParsedProductImport(
                parsed.byteSize(), parsed.sha256(), parsed.rows().size(), typedRows));
    }
}
