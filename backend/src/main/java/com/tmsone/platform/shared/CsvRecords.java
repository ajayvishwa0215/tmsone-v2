package com.tmsone.platform.shared;

import java.util.ArrayList;
import java.util.List;

/** Tokenizes CSV using doubled quotes, preserving commas and line breaks inside quoted fields. */
public final class CsvRecords {
    private CsvRecords() { }

    public static List<List<String>> parse(String text) {
        List<List<String>> records = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        boolean closed = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        quoted = false;
                        closed = true;
                    }
                } else field.append(c);
                continue;
            }
            if (c == ',' || c == '\r' || c == '\n') {
                row.add(field.toString());
                field.setLength(0);
                closed = false;
                if (c != ',') {
                    if (row.stream().anyMatch(s -> !s.isBlank())) records.add(row);
                    row = new ArrayList<>();
                    if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                }
            } else if (c == '"' && field.isEmpty() && !closed) {
                quoted = true;
            } else if (c == '"' || closed || c == '\0') {
                throw new IllegalArgumentException("Malformed quoted CSV field");
            } else {
                field.append(c);
            }
        }
        if (quoted) throw new IllegalArgumentException("An enclosed CSV field was not closed");
        row.add(field.toString());
        if (row.stream().anyMatch(s -> !s.isBlank())) records.add(row);
        return records;
    }
}
