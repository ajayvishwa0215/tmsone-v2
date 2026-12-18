package com.tmsone.platform.commercial;

import com.tmsone.platform.commercial.CommercialRateInputs.Terms;
import com.tmsone.platform.shared.ExcelImport;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;

final class CommercialRateExcel {
    private static final String SHEET="Rates";
    private static final int MAX_ROWS=500;
    private static final Pattern CHARGE=Pattern.compile("^accessorials\\[(\\d+)]");
    private static final Pattern AMOUNT=Pattern.compile("[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)");

    private CommercialRateExcel() { }

    record Target(UUID customerId,UUID contractId,String contractCode,String contractName,
                  @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate effectiveFrom) { }

    static ResponseEntity<byte[]> template(boolean rtl) {
        List<String> headers=new ArrayList<>(CommercialRateCsv.REQUIRED);
        headers.addAll(CommercialRateCsv.OPTIONAL);
        var example=Map.ofEntries(
            Map.entry("origin",rtl ? "جبل علي" : "Jebel Ali"),
            Map.entry("destination",rtl ? "القوز" : "Al Quoz"),
            Map.entry("basis","PER_TRIP"),
            Map.entry("unit_rate","425.00"),
            Map.entry("equipment","BOX_TRUCK"),
            Map.entry("service_type","STANDARD"),
            Map.entry("fuel_surcharge_pct","5"),
            Map.entry("effective_from","2026-12-15"),
            Map.entry("effective_to","2027-03-31"),
            Map.entry("toll","12.00"),
            Map.entry("notes",rtl ? "تعرفة مثال للنقل المحلي" : "Example local transport tariff")
        );
        return ExcelImport.template("tmsOne.ai-rates-import-template.xlsx",rtl,List.of(new ExcelImport.TemplateSheet(SHEET,headers,example)),
            rtl ? List.of(
                "أضف حتى 500 صف من الأسعار لعقد واحد. اختر العقد أو أنشئه في شاشة الرفع.",
                "الحقول المطلوبة: origin، destination، basis، unit_rate. أبقِ أسماء الأوراق ورؤوس الأعمدة كما هي.",
                "استخدم YYYY-MM-DD للتواريخ وعملة الفوترة للفرع. عند ترك effective_from فارغاً يُستخدم تاريخ السريان الافتراضي.",
                "الأساس: PER_TRIP أو PER_KM أو PER_TONNE أو PER_PALLET أو PER_DAY أو FIXED_LANE أو MIXED_TARIFF.",
                "يتطلب MIXED_TARIFF سعراً متغيراً لكل كيلومتر. أدخل رسوم الوقود كنسبة من 0 إلى 100.",
                "يستورد الملف الأسعار كمسودات تخضع للموافقة المعتادة."
            ) : List.of(
                "Enter up to 500 rates for one contract. Select an existing contract or create one on the upload screen.",
                "Required fields are origin, destination, basis and unit_rate. Keep the worksheet and column names unchanged.",
                "Use YYYY-MM-DD for dates and the branch billing currency. A blank effective_from uses the default effective date.",
                "Basis codes: PER_TRIP, PER_KM, PER_TONNE, PER_PALLET, PER_DAY, FIXED_LANE or MIXED_TARIFF.",
                "MIXED_TARIFF requires a variable price per kilometre. Enter the fuel surcharge as a percentage from 0 to 100.",
                "Rates are imported as drafts and follow the existing approval workflow."
            ));
    }

    static List<ExcelImport.InputRow> read(MultipartFile file) {
        var workbook=ExcelImport.read(file);
        workbook.requireSheets(Set.of(SHEET));
        var rows=workbook.rows(SHEET,Set.copyOf(CommercialRateCsv.REQUIRED),Set.copyOf(CommercialRateCsv.OPTIONAL));
        if (rows.isEmpty()) throw new ExcelImport.Problem("EMPTY_FILE");
        if (rows.size()>MAX_ROWS) throw new ExcelImport.Problem("ROW_LIMIT");
        return rows;
    }

    static Candidate parse(ExcelImport.InputRow input,String currency,LocalDate from,Validator validator,boolean rtl) {
        List<ExcelImport.Issue> issues=new ArrayList<>();
        Terms terms=CommercialRateCsv.terms(input::value,
            field -> decimal(input,field,issues),
            field -> date(input,field,issues),
            currency,from);
        for (var violation : validator.validate(terms).stream().sorted(Comparator.comparing(v -> v.getPropertyPath().toString())).toList()) {
            String field=column(terms,violation);
            if (issues.stream().anyMatch(issue -> field.equals(issue.field()))) continue;
            String code=switch (violation.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName()) {
                case "NotBlank","NotNull" -> "REQUIRED";
                case "Size" -> "TOO_LONG";
                case "DecimalMin","DecimalMax","Digits" -> "NUMBER_OUT_OF_RANGE";
                default -> "INVALID_VALUE";
            };
            issues.add(input.issue(field,code,rtl ? null : violation.getMessage()));
        }
        return new Candidate(input,terms,issues);
    }

    private static String column(Terms terms,ConstraintViolation<Terms> violation) {
        String path=violation.getPropertyPath().toString();
        var charge=CHARGE.matcher(path);
        if (charge.find()) return terms.accessorials().get(Integer.parseInt(charge.group(1))).code().toLowerCase(Locale.ROOT);
        return path.replaceAll("([A-Z])","_$1").toLowerCase(Locale.ROOT);
    }

    private static BigDecimal decimal(ExcelImport.InputRow input,String field,List<ExcelImport.Issue> issues) {
        String value=input.value(field);
        if (value==null) return null;
        if (value.length()<=50 && AMOUNT.matcher(value).matches()) return new BigDecimal(value);
        issues.add(input.issue(field,"INVALID_NUMBER",null));
        return null;
    }

    private static LocalDate date(ExcelImport.InputRow input,String field,List<ExcelImport.Issue> issues) {
        String value=input.value(field);
        if (value==null) return null;
        try {
            LocalDate date=LocalDate.parse(value);
            if (date.getYear()>0 && date.getYear()<=9999) return date;
        } catch (DateTimeParseException ignored) { }
        issues.add(input.issue(field,"INVALID_DATE",null));
        return null;
    }

    record Candidate(ExcelImport.InputRow input,Terms terms,List<ExcelImport.Issue> issues) {
        boolean hasError() { return issues.stream().anyMatch(issue -> "ERROR".equals(issue.severity())); }
        void error(String field,String code,String message) { issues.add(input.issue(field,code,message)); }
        void warning(String field,String code,String message) {
            issues.add(new ExcelImport.Issue(input.cell(field),field,code,message,"WARNING"));
        }
        ExcelImport.Row preview(String contractCode) {
            String origin=terms.origin(),destination=terms.destination();
            String summary=origin==null || destination==null ? null : text(origin)+" → "+text(destination);
            return new ExcelImport.Row(input.sheet(),input.row(),contractCode,summary,List.copyOf(issues));
        }
        private static String text(String value) { return value.length()<=240 ? value : value.substring(0,240); }
    }
}
