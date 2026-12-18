package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialRateStore.invalid;

import com.tmsone.platform.shared.CsvRecords;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import org.springframework.web.multipart.MultipartFile;

final class CommercialRateCsv {
    static final List<String> REQUIRED = List.of("origin","destination","basis","unit_rate");
    private static final List<String> ACCESSORIAL_COLUMNS = List.of("waiting","detention","toll","loading","unloading","other");
    static final List<String> OPTIONAL = List.of("equipment","service_type","currency","variable_km_rate",
        "minimum_charge","fuel_surcharge_pct","effective_from","effective_to","waiting","detention","toll","loading","unloading","other","notes");

    private CommercialRateCsv() { }

    static List<Line> read(MultipartFile file, String currency, LocalDate effectiveFrom) {
        if (file.isEmpty() || file.getSize() > 512 * 1024) throw invalid("Choose a UTF-8 CSV file up to 512 KB");
        String content;
        try {
            content = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file.getBytes())).toString();
        } catch (IOException error) {
            throw invalid("Could not read rate sheet as UTF-8 CSV");
        }
        if (content.startsWith("\uFEFF")) content=content.substring(1);
        List<List<String>> records;
        try { records=CsvRecords.parse(content); }
        catch (IllegalArgumentException error) { throw invalid(error.getMessage()); }
        if (records.size() < 2 || records.size() > 501) throw invalid("Upload a rate sheet with 1 to 500 tariff rows");
        List<String> headers = records.getFirst().stream().map(value -> value.strip().toLowerCase(Locale.ROOT)).toList();
        if (!headers.containsAll(REQUIRED) || headers.stream().distinct().count()!=headers.size()
                || headers.stream().anyMatch(header -> !REQUIRED.contains(header) && !OPTIONAL.contains(header))) {
            throw invalid("CSV header names are missing, repeated or unknown. Use the rates template");
        }
        List<Line> lines = new ArrayList<>();
        for (int i=1; i<records.size(); i++) {
            List<String> values=records.get(i);
            if (values.size()!=headers.size()) throw invalid("CSV row "+(i+1)+" has the wrong number of columns");
            Map<String,String> row=new LinkedHashMap<>();
            for (int j=0; j<headers.size(); j++) row.put(headers.get(j),values.get(j).strip());
            lines.add(new Line(i+1,terms(row,currency,effectiveFrom,i+1)));
        }
        return lines;
    }

    private static CommercialRateInputs.Terms terms(Map<String,String> row,String currency,LocalDate from,int number) {
        try {
            return terms(row::get,field -> decimal(row.get(field)),field -> date(row.get(field)),currency,from);
        } catch (NumberFormatException | DateTimeParseException error) {
            throw invalid("CSV row "+number+" contains an invalid amount or date. Use decimal points and dates in YYYY-MM-DD format");
        }
    }

    static CommercialRateInputs.Terms terms(Function<String,String> text,Function<String,BigDecimal> decimal,
                                            Function<String,LocalDate> date,String currency,LocalDate from) {
        List<CommercialRateInputs.ChargeInput> charges=new ArrayList<>();
        for (String column : ACCESSORIAL_COLUMNS) {
            BigDecimal charge=decimal.apply(column);
            if (charge!=null && charge.signum()!=0) charges.add(new CommercialRateInputs.ChargeInput(token(column),charge));
        }
        String currencyToken=token(text.apply("currency"));
        LocalDate effectiveFrom=date.apply("effective_from");
        return new CommercialRateInputs.Terms(null,null,null,null,text.apply("origin"),text.apply("destination"),
            token(text.apply("equipment")),token(text.apply("service_type")),token(text.apply("basis")),
            currencyToken==null ? currency : currencyToken,decimal.apply("unit_rate"),decimal.apply("variable_km_rate"),
            decimal.apply("minimum_charge"),decimal.apply("fuel_surcharge_pct"),effectiveFrom==null ? from : effectiveFrom,
            date.apply("effective_to"),charges,text.apply("notes"),null,null,null,null,null);
    }

    private static BigDecimal decimal(String value) { return value==null || value.isBlank() ? null : new BigDecimal(value); }
    private static LocalDate date(String value) { return value==null || value.isBlank() ? null : LocalDate.parse(value); }
    private static String token(String value) { return value==null || value.isBlank() ? null : value.toUpperCase(Locale.ROOT); }

    record Line(int row, CommercialRateInputs.Terms terms) { }
}
