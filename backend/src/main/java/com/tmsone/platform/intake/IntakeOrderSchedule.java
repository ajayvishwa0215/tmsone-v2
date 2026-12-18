package com.tmsone.platform.intake;

import static com.tmsone.platform.intake.DocumentIntakeFields.digits;
import static com.tmsone.platform.intake.DocumentIntakeFields.normalize;

import com.tmsone.platform.intake.DocumentIntakeExtract.TextRow;
import com.tmsone.platform.intake.DocumentIntakeFields.Field;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Reads explicitly labelled columns in a transport order's schedule and freight table. */
final class IntakeOrderSchedule {
    private static final float COLUMN_PADDING = 2f;
    private static final float RIGHT = Float.POSITIVE_INFINITY;
    private static final String CLOCK = "[0-9]{1,2}:[0-9]{2}";
    private static final Pattern WINDOW = Pattern.compile(
        "^(.*?)\\s+window\\s*:\\s*(" + CLOCK + ")\\s*(?:[-–—−]|to)\\s*(" + CLOCK + ")\\s+(.+)$",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern OFFSET = Pattern.compile("(?i)^(?:UTC|GMT)([+-][0-9]{1,2}(?::?[0-9]{2})?)?$");
    private static final Pattern FREIGHT = Pattern.compile(
        "(?i)^([A-Z]{3})\\s+([0-9]{1,3}(?:,[0-9]{3}){1,4}(?:\\.[0-9]{1,2})?|[0-9]{1,14}(?:\\.[0-9]{1,2})?)"
            + "\\s*(?:\\(\\s*(?:excl\\.?|excluding|exclusive of|before)\\s+VAT\\s*\\)|(?:excl\\.?|excluding|exclusive of|before)\\s+VAT)$");
    private static final Pattern PAYMENT_TERMS = Pattern.compile("(?i)\\s+net [0-9]{1,3} days?\\b");
    private static final Pattern FTL = Pattern.compile("\\b(?:ftl|full truck[ -]?load)\\b");
    private static final Pattern LTL = Pattern.compile("\\b(?:ltl|less than truck[ -]?load|part[ -]?load)\\b");
    private static final Pattern NEXT_SECTION = Pattern.compile(
        "^(?:[0-9]+[.)]\\s*)?(?:cargo (?:specification|details)\\b|special instructions\\b|documents required\\b)");
    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
        DateTimeFormatter.ISO_LOCAL_DATE, dateFormat("MMM d, uuuu"), dateFormat("MMMM d, uuuu"),
        dateFormat("d MMM uuuu"), dateFormat("d MMMM uuuu"));
    private static final DateTimeFormatter LOCAL_TIME = DateTimeFormatter.ofPattern("H:mm",Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter ORDER_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm",Locale.ROOT);

    private enum Column {
        PICKUP("requested pickup"), DELIVERY("expected delivery"), SERVICE("service & mode"), FREIGHT("freight & billing");

        private final String label;

        Column(String label) {
            this.label = label;
        }
    }

    private record Header(Column column,float left) { }

    private IntakeOrderSchedule() { }

    static List<Field> suggestions(List<TextRow> rows,ZoneId branchZone,String branchCurrency) {
        var suggestions = new ArrayList<Field>();
        for (int index=0; index<rows.size(); index++) {
            TextRow row = rows.get(index);
            List<Header> headers = headers(row);
            for (int column=0; column<headers.size(); column++) {
                Header header = headers.get(column);
                float right = column+1 == headers.size() ? RIGHT : headers.get(column+1).left()-COLUMN_PADDING;
                List<String> lines = cell(rows,index,header.left()-COLUMN_PADDING,right);
                if (lines.isEmpty()) continue;
                String evidence = String.join(" ",lines);
                String value = switch (header.column()) {
                    case PICKUP, DELIVERY -> appointment(evidence,branchZone,header.column() == Column.DELIVERY);
                    case SERVICE -> service(evidence);
                    case FREIGHT -> freight(lines,branchCurrency);
                };
                if (value == null) continue;
                String key = switch (header.column()) {
                    case PICKUP -> "pickupAt";
                    case DELIVERY -> "deliveryAt";
                    case SERVICE -> "service";
                    case FREIGHT -> "rate";
                };
                suggestions.add(new Field(key,value,88,row.page(),"PDF_TEXT",evidence,false));
            }
        }
        return List.copyOf(suggestions);
    }

    private static List<Header> headers(TextRow row) {
        var headers = new ArrayList<Header>();
        for (var word : row.words()) {
            String remaining = normalize(row.column(word.left(),RIGHT));
            for (Column column : Column.values()) {
                if (remaining.equals(column.label) || remaining.startsWith(column.label + " ")) {
                    headers.add(new Header(column,word.left()));
                    break;
                }
            }
        }
        if (headers.stream().map(Header::column).distinct().count() != Column.values().length
                || headers.size() != Column.values().length) return List.of();
        for (int column=0; column<headers.size(); column++) {
            Header header = headers.get(column);
            float right = column+1 == headers.size() ? RIGHT : headers.get(column+1).left()-COLUMN_PADDING;
            if (!normalize(row.column(header.left(),right)).equals(header.column().label)) return List.of();
        }
        return headers;
    }

    private static List<String> cell(List<TextRow> rows,int index,float left,float right) {
        var lines = new ArrayList<String>();
        int page = rows.get(index).page();
        for (int next=index+1; next<rows.size() && next<=index+5; next++) {
            TextRow row = rows.get(next);
            if (row.page() != page || NEXT_SECTION.matcher(normalize(row.column(Float.NEGATIVE_INFINITY,RIGHT))).find()) break;
            String value = row.column(left,right);
            if (!value.isBlank()) lines.add(value);
        }
        return lines;
    }

    private static String appointment(String source,ZoneId branchZone,boolean deadline) {
        if (branchZone == null) return null;
        var window = WINDOW.matcher(digits(source));
        if (!window.matches()) return null;
        LocalDate date = date(window.group(1));
        ZoneOffset sourceOffset = offset(window.group(4),branchZone);
        if (date == null || sourceOffset == null) return null;
        try {
            var start = date.atTime(LocalTime.parse(window.group(2),LOCAL_TIME));
            var end = date.atTime(LocalTime.parse(window.group(3),LOCAL_TIME));
            if (end.isBefore(start) || !branchZone.getRules().getValidOffsets(start).equals(List.of(sourceOffset))
                    || !branchZone.getRules().getValidOffsets(end).equals(List.of(sourceOffset))) return null;
            return ORDER_TIME.format(deadline ? end : start);
        } catch (DateTimeException invalid) {
            return null;
        }
    }

    private static ZoneOffset offset(String text,ZoneId branchZone) {
        String source = normalize(text);
        if ("gulf standard time".equals(source)
                || "gst".equals(source) && List.of("Asia/Dubai","Asia/Muscat").contains(branchZone.getId())) {
            return ZoneOffset.ofHours(4);
        }
        var explicit = OFFSET.matcher(source);
        if (!explicit.matches()) return null;
        try {
            return explicit.group(1) == null ? ZoneOffset.UTC : ZoneOffset.of(explicit.group(1));
        } catch (DateTimeException invalid) {
            return null;
        }
    }

    private static LocalDate date(String text) {
        for (var format : DATE_FORMATS) {
            try {
                return LocalDate.parse(text.strip(),format);
            } catch (DateTimeException ignored) {
                // Try another explicitly unambiguous date format.
            }
        }
        return null;
    }

    private static DateTimeFormatter dateFormat(String pattern) {
        return new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern)
            .toFormatter(Locale.ENGLISH).withResolverStyle(ResolverStyle.STRICT);
    }

    private static String freight(List<String> lines,String branchCurrency) {
        String amountLine = PAYMENT_TERMS.split(String.join(" ",lines),2)[0].strip();
        var amount = FREIGHT.matcher(digits(amountLine));
        if (!amount.matches() || !amount.group(1).equalsIgnoreCase(branchCurrency)) return null;
        String decimal = amount.group(2).replace(",","");
        return decimal.split("\\.",2)[0].length() <= 14 ? decimal : null;
    }

    private static String service(String source) {
        String text = normalize(source);
        boolean full = FTL.matcher(text).find();
        boolean part = LTL.matcher(text).find();
        if (full == part) return null;
        return full ? "FULL_TRUCKLOAD" : "PART_LOAD";
    }
}
