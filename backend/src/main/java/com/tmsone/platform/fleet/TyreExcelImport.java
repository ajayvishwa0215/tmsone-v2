package com.tmsone.platform.fleet;

import com.tmsone.platform.fleet.TyreInputs.Register;
import com.tmsone.platform.shared.ExcelImport;
import com.tmsone.platform.shared.ExcelImport.Created;
import com.tmsone.platform.shared.ExcelImport.InputRow;
import com.tmsone.platform.shared.ExcelImport.Issue;
import com.tmsone.platform.shared.ExcelImport.Report;
import com.tmsone.platform.shared.ExcelImport.Row;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
class TyreExcelImport {
    private static final String SHEET = "Tyres";
    private static final List<String> HEADERS = List.of("serial", "brand_model", "tyre_size", "purchased_on",
        "purchase_cost", "initial_tread_mm", "supplier", "store_location", "notes");
    private static final Set<String> REQUIRED = Set.of("serial", "brand_model", "tyre_size", "purchased_on",
        "purchase_cost", "initial_tread_mm", "store_location");
    private static final Set<String> OPTIONAL = Set.of("supplier", "notes");
    private static final Map<String, String> FIELD_NAMES = Map.of("brandModel", "brand_model", "tyreSize", "tyre_size",
        "purchasedOn", "purchased_on", "purchaseCost", "purchase_cost", "initialTreadMm", "initial_tread_mm",
        "storeLocation", "store_location");
    private static final Pattern DECIMAL = Pattern.compile("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)");
    private static final int MAX_ROWS = 500;

    private final TyreReadStore store;
    private final TyreLifecycleService tyres;
    private final Validator validator;
    private final TransactionTemplate writes;

    TyreExcelImport(TyreReadStore store, TyreLifecycleService tyres, Validator validator, PlatformTransactionManager manager) {
        this.store = store;
        this.tyres = tyres;
        this.validator = validator;
        this.writes = new TransactionTemplate(manager);
    }

    ResponseEntity<byte[]> template(boolean arabic) {
        var example = Map.of("serial", "SAMPLE-TYRE-001", "brand_model", "Bridgestone R-Steer 002",
            "tyre_size", "315/80 R22.5", "purchased_on", "2026-01-15", "purchase_cost", "915.75", "initial_tread_mm", "17.5",
            "supplier", arabic ? "مورد إطارات الخليج" : "Gulf Tyre Supply", "store_location", "TYRE-RACK-01",
            "notes", arabic ? "إطار احتياطي في المخزون" : "Spare tyre held in stock");
        return ExcelImport.template("tmsOne.ai-tyres-import-template.xlsx", arabic,
            List.of(new ExcelImport.TemplateSheet(SHEET, HEADERS, example)), arabic ? List.of(
                "أدخل صفًا واحدًا لكل إطار. يجب أن يكون الرقم التسلسلي فريدًا في المؤسسة. نسّق أرقام الإطارات كنص للاحتفاظ بالأصفار في بدايتها.",
                "أدخل تاريخ الشراء بصيغة YYYY-MM-DD. استخدم تاريخ العمل في الفرع أو تاريخًا أسبق.",
                "أدخل تكلفة الشراء بعملة الفرع وعمق النقشة الأولي بالملليمتر (من ٠ إلى ٦٠). يسمح الحقلان بمنزلتين عشريتين.",
                "أدخل موقع التخزين. المورد والملاحظات اختياريان. تُسجَّل الإطارات في المخزون.",
                "راجع كل صف قبل الاستيراد. يجب تصحيح جميع الأخطاء أولًا. الحد الأقصى ٥٠٠ صف."
            ) : List.of(
                "Enter one row per tyre. Serial numbers must be unique within the organisation. Format serials as text to retain leading zeros.",
                "Enter the purchase date as YYYY-MM-DD. Use the branch business date or an earlier date.",
                "Enter purchase cost in the branch currency and initial tread depth in millimetres (0 to 60). Both allow two decimal places.",
                "Enter the store location. Supplier and notes are optional. Tyres are registered in stock.",
                "Review every row before importing. Correct all errors first. Maximum 500 rows."
            ));
    }

    @Transactional(readOnly = true)
    public Report review(TyreScope scope, MultipartFile file, boolean arabic) {
        try {
            return report(validate(scope, read(file), arabic), List.of());
        } catch (ExcelImport.Problem problem) {
            return Report.rejected(problem.code());
        }
    }

    Report commit(TyreScope scope, MultipartFile file, boolean arabic) {
        try {
            var rows = read(file);
            return writes.execute(transaction -> {
                tyres.lockBranch(scope);
                var batch = validate(scope, rows, arabic);
                var preview = report(batch, List.of());
                if (!preview.ready()) return preview;

                List<Created> created = new ArrayList<>(batch.size());
                for (var row : batch) {
                    try {
                        created.add(new Created(tyres.persistRegistration(scope, row.input()), row.input().serial()));
                    } catch (ResponseStatusException conflict) {
                        if (!conflict.getStatusCode().equals(HttpStatus.CONFLICT)) throw conflict;
                        row.alreadyRegistered();
                        transaction.setRollbackOnly();
                        return report(batch, List.of());
                    }
                }
                return report(batch, created);
            });
        } catch (ExcelImport.Problem problem) {
            return Report.rejected(problem.code());
        }
    }

    private static List<InputRow> read(MultipartFile file) {
        var workbook = ExcelImport.read(file);
        workbook.requireSheets(Set.of(SHEET));
        var rows = workbook.rows(SHEET, REQUIRED, OPTIONAL);
        if (rows.isEmpty()) throw new ExcelImport.Problem("EMPTY_FILE");
        if (rows.size() > MAX_ROWS) throw new ExcelImport.Problem("ROW_LIMIT");
        return rows;
    }

    private List<Review> validate(TyreScope scope, List<InputRow> sources, boolean arabic) {
        var branch = store.branch(scope);
        List<Review> batch = new ArrayList<>(sources.size());
        Map<String, List<Review>> serials = new LinkedHashMap<>();
        for (InputRow source : sources) {
            var row = new Review(source, arabic, branch.currency());
            row.read(validator, branch.asOf());
            batch.add(row);
            String serial = row.input().serial();
            if (serial != null && serial.length() <= 60) serials.computeIfAbsent(serial, ignored -> new ArrayList<>()).add(row);
        }
        var registered = store.registeredSerials(scope, serials.keySet());
        serials.forEach((serial, rows) -> {
            for (Review row : rows) {
                if (registered.contains(serial)) row.alreadyRegistered();
                else if (rows.size() > 1) row.add("serial", "DUPLICATE_IN_FILE", "Use this tyre serial only once per workbook.",
                    "استخدم الرقم التسلسلي للإطار مرة واحدة فقط في المصنف.");
            }
        });
        return batch;
    }

    private static Report report(List<Review> batch, List<Created> created) {
        return new Report(null, batch.stream().map(Review::result).toList(), List.copyOf(created));
    }

    private static final class Review {
        private final InputRow source;
        private final boolean arabic;
        private final String currency;
        private final List<Issue> issues = new ArrayList<>();
        private Register input;

        Review(InputRow source, boolean arabic, String currency) {
            this.source = source;
            this.arabic = arabic;
            this.currency = currency;
        }

        Register input() { return input; }

        void read(Validator validator, LocalDate today) {
            String serial = source.value("serial");
            input = new Register(serial == null ? null : TyreLifecycleService.registrationSerial(serial),
                source.value("brand_model"), source.value("tyre_size"), purchaseDate(today), decimal("purchase_cost"),
                decimal("initial_tread_mm"), source.value("supplier"), source.value("store_location"), source.value("notes"));
            validator.validate(input).stream()
                .sorted(Comparator.comparing(violation -> violation.getPropertyPath().toString()))
                .forEach(violation -> {
                    var descriptor = violation.getConstraintDescriptor();
                    String property = violation.getPropertyPath().toString();
                    String field = FIELD_NAMES.getOrDefault(property, property);
                    if (issues.stream().anyMatch(issue -> field.equals(issue.field()))) return;
                    switch (descriptor.getAnnotation().annotationType().getSimpleName()) {
                        case "NotBlank", "NotNull" -> add(field, "REQUIRED", "Enter a value for this field.", "أدخل قيمة لهذا الحقل.");
                        case "Size" -> {
                            Object max = descriptor.getAttributes().get("max");
                            add(field, "TOO_LONG", "Enter up to " + max + " characters.", "أدخل " + max + " حرفًا كحد أقصى.");
                        }
                        default -> invalidNumber(field);
                    }
                });
        }

        void add(String field, String code, String english, String translated) {
            issues.add(source.issue(field, code, arabic ? translated : english));
        }

        void alreadyRegistered() {
            add("serial", "ALREADY_EXISTS", "This tyre serial is already registered in the organisation.",
                "هذا الرقم التسلسلي للإطار مسجّل بالفعل في المؤسسة.");
        }

        private LocalDate purchaseDate(LocalDate today) {
            String value = source.value("purchased_on");
            if (value == null) return null;
            try {
                LocalDate date = LocalDate.parse(value);
                if (date.getYear() < 1 || date.getYear() > 9999) throw new DateTimeParseException("Year out of range", value, 0);
                if (date.isAfter(today)) add("purchased_on", "FUTURE_DATE", "Use the branch business date or an earlier date.",
                    "استخدم تاريخ العمل في الفرع أو تاريخًا أسبق.");
                return date;
            } catch (DateTimeParseException invalid) {
                add("purchased_on", "INVALID_DATE", "Enter the purchase date in YYYY-MM-DD format.", "أدخل تاريخ الشراء بصيغة YYYY-MM-DD.");
                return null;
            }
        }

        private BigDecimal decimal(String field) {
            String value = source.value(field);
            if (value == null) return null;
            if (value.length() <= 40 && DECIMAL.matcher(value).matches()) return new BigDecimal(value).stripTrailingZeros();
            invalidNumber(field);
            return null;
        }

        private void invalidNumber(String field) {
            if ("purchase_cost".equals(field)) {
                add(field, "INVALID_NUMBER", "Enter a non-negative cost with up to 12 whole digits and two decimal places.",
                    "أدخل تكلفة غير سالبة بما يصل إلى ١٢ رقمًا صحيحًا ومنزلتين عشريتين.");
            } else {
                add(field, "INVALID_NUMBER", "Enter a tread depth from 0 to 60 mm with up to two decimal places.",
                    "أدخل عمق النقشة من ٠ إلى ٦٠ ملم وبحد أقصى منزلتين عشريتين.");
            }
        }

        Row result() {
            String cost = input.purchaseCost() == null ? null : currency + " " + input.purchaseCost().toPlainString();
            String tread = input.initialTreadMm() == null ? null
                : input.initialTreadMm().toPlainString() + (arabic ? " مم" : " mm");
            String date = input.purchasedOn() == null ? null : input.purchasedOn().toString();
            String summary = Stream.of(input.brandModel(), input.tyreSize(), input.storeLocation(), cost, tread, date)
                .filter(Objects::nonNull)
                .collect(Collectors.joining(" · "));
            return new Row(source.sheet(), source.row(), input.serial(), summary, List.copyOf(issues));
        }
    }
}
