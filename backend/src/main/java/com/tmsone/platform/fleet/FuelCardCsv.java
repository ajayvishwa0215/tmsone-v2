package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.FleetOperatingData.invalid;

import com.tmsone.platform.shared.CsvRecords;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.web.multipart.MultipartFile;

final class FuelCardCsv {
    private static final Set<String> REQUIRED = Set.of("vehicle_registration", "transaction_at", "fuel_type", "litres",
        "price_per_litre", "odometer_km", "receipt_reference");

    private FuelCardCsv() { }

    static List<Row> read(MultipartFile file) {
        if (file.isEmpty() || file.getSize() > 512 * 1024) throw invalid("Choose a UTF-8 CSV file up to 512 KB");
        String content;
        try {
            content = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file.getBytes())).toString();
        } catch (IOException error) {
            throw invalid("Could not read the file as UTF-8 CSV");
        }
        if (content.startsWith("\uFEFF")) content = content.substring(1);
        List<List<String>> records;
        try {
            records = CsvRecords.parse(content);
        } catch (IllegalArgumentException error) {
            throw invalid(error.getMessage());
        }
        if (records.size() < 2 || records.size() > 1001) throw invalid("The CSV must contain 1 to 1,000 transaction rows");

        List<String> headers = records.getFirst().stream().map(s -> s.strip().toLowerCase(Locale.ROOT)).toList();
        if (!headers.containsAll(REQUIRED) || headers.stream().anyMatch(String::isBlank)
                || headers.stream().distinct().count() != headers.size()) {
            throw invalid("CSV headers are missing or repeated. Use the Fuel template.");
        }

        List<Row> rows = new ArrayList<>();
        for (int i = 1; i < records.size(); i++) {
            List<String> fields = records.get(i);
            if (fields.size() != headers.size()) throw invalid("CSV record " + (i + 1) + " has the wrong number of columns");
            Map<String, String> values = new HashMap<>();
            for (int j = 0; j < headers.size(); j++) values.put(headers.get(j), fields.get(j).strip());
            rows.add(new Row(i + 1, values));
        }
        return rows;
    }

    record Row(int number, Map<String, String> fields) {
        String value(String column) { return fields.getOrDefault(column, ""); }
    }
}
