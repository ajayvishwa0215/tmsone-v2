package com.tmsone.platform.fleet;

import com.tmsone.platform.shared.ExcelImport;
import com.tmsone.platform.shared.ExcelImport.Created;
import com.tmsone.platform.shared.ExcelImport.InputRow;
import com.tmsone.platform.shared.ExcelImport.Issue;
import com.tmsone.platform.shared.ExcelImport.Report;
import com.tmsone.platform.shared.ExcelImport.Row;
import com.tmsone.platform.shared.ExcelImport.TemplateSheet;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
class OpeningStockExcel {
    private static final String SHEET = "Opening Stock";
    private static final String SKU = "sku";
    private static final String STORE = "store_code";
    private static final String BIN = "bin";
    private static final String QUANTITY = "quantity";
    private static final String COST = "unit_cost";
    private static final String DATE = "opening_date";
    private static final String NOTES = "notes";
    private static final List<String> HEADERS = List.of(SKU, STORE, BIN, QUANTITY, COST, DATE, NOTES);
    private static final Set<String> REQUIRED = Set.of(SKU, STORE, BIN, QUANTITY, COST);
    private static final Set<String> OPTIONAL = Set.of(DATE, NOTES);
    private static final Pattern DECIMAL = Pattern.compile("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)");
    private static final int MAX_ROWS = 500;

    private final WorkshopPartsStore store;
    private final SparePartsService parts;

    OpeningStockExcel(WorkshopPartsStore store, SparePartsService parts) {
        this.store = store;
        this.parts = parts;
    }

    ResponseEntity<byte[]> template(boolean arabic) {
        return ExcelImport.template("tmsOne.ai-spare-parts-opening-stock-template.xlsx", arabic, List.of(
            new TemplateSheet(SHEET, HEADERS, Map.of(SKU, "SAMPLE-OIL-FILTER", STORE, "SAMPLE-STORE", BIN, "A-01",
                QUANTITY, "12", COST, "36.75", NOTES, arabic ? "رصيد افتتاحي بعد الجرد" : "Opening balance after stock count"))),
            arabic ? List.of(
                "أدخل رمز قطعة الغيار ورمز المخزن المسجلين للفرع المحدد، ثم أدخل رمز الخانة.",
                "أدخل صفًا واحدًا لكل قطعة ومخزن وخانة. استخدم هذه الورقة للخانات التي لم يُسجل فيها رصيد لهذه القطعة.",
                "أدخل كمية أكبر من صفر حتى ٣ منازل عشرية وتكلفة وحدة بعملة الفرع حتى ٤ منازل عشرية.",
                "أدخل تاريخًا بصيغة YYYY-MM-DD أو اتركه فارغًا لاستخدام تاريخ العمل في الفرع. لا تُقبل التواريخ المستقبلية.",
                "راجع كل صف قبل الترحيل. لا يتم ترحيل أي صف عند وجود أخطاء. الحد الأقصى ٥٠٠ صف."
            ) : List.of(
                "Enter an existing spare part SKU and store code for the selected branch, then enter the bin code.",
                "Enter one row per part, store and bin. Use this worksheet for bins without a recorded balance for that part.",
                "Enter a quantity above zero with up to 3 decimals and a unit cost in the branch currency with up to 4 decimals.",
                "Enter a date as YYYY-MM-DD or leave it blank to use the branch business date. Future dates are invalid.",
                "Review every row before posting. Rows are posted together after all errors are resolved. Maximum 500 rows."
            ));
    }

    @Transactional(readOnly = true)
    public Report review(WorkshopScope scope, MultipartFile file, boolean arabic) {
        return process(scope, file, arabic, false);
    }

    @Transactional
    public Report commit(WorkshopScope scope, MultipartFile file, boolean arabic) {
        return process(scope, file, arabic, true);
    }

    private Report process(WorkshopScope scope, MultipartFile file, boolean arabic, boolean commit) {
        List<InputRow> rows;
        try {
            var book = ExcelImport.read(file);
            book.requireSheets(Set.of(SHEET));
            rows = book.rows(SHEET, REQUIRED, OPTIONAL);
        } catch (ExcelImport.Problem problem) {
            return Report.rejected(problem.code());
        }
        if (rows.isEmpty()) return Report.rejected("EMPTY_FILE");
        if (rows.size() > MAX_ROWS) return Report.rejected("ROW_LIMIT");
        if (commit) store.lockBranch(scope);

        List<Review> reviews = validate(scope, rows, arabic);
        var preview = new Report(null, reviews.stream().map(Review::result).toList(), List.of());
        if (!commit || !preview.ready()) return preview;

        List<Created> created = new ArrayList<>(rows.size());
        for (Review review : reviews) {
            UUID id = parts.postOpeningStock(scope, review.key.partId(), review.key.storeId(), review.key.bin(),
                review.quantity, review.cost, review.date, review.notes);
            created.add(new Created(id, review.reference));
        }
        return new Report(null, preview.rows(), created);
    }

    private List<Review> validate(WorkshopScope scope, List<InputRow> rows, boolean arabic) {
        Set<String> skus = codes(rows, SKU, 60);
        Set<String> storeCodes = codes(rows, STORE, 40);
        Set<String> bins = codes(rows, BIN, 60);
        Map<String, UUID> partIds = lookup(scope, skus, """
            SELECT id,sku AS code FROM fleet_spare_parts WHERE tenant_id=:tenant AND branch_id=:branch AND sku IN (:codes)
            """);
        Map<String, UUID> storeIds = lookup(scope, storeCodes, """
            SELECT id,code FROM fleet_stores WHERE tenant_id=:tenant AND branch_id=:branch AND code IN (:codes)
            """);
        Set<BalanceKey> balances = balances(scope, partIds, storeIds, bins);
        LocalDate today = store.today(scope);
        String currency = store.currency(scope).strip();
        Map<BalanceKey, Review> seen = new HashMap<>();
        List<Review> reviews = new ArrayList<>(rows.size());
        for (InputRow row : rows) {
            Review review = new Review(row, arabic);
            reviews.add(review);
            String sku = review.code(SKU, 60);
            String storeCode = review.code(STORE, 40);
            String bin = review.code(BIN, 60);
            review.reference = sku == null || storeCode == null || bin == null ? sku : sku + " · " + storeCode + " · " + bin;
            UUID partId = sku == null ? null : partIds.get(sku);
            if (sku != null && partId == null) {
                review.add(SKU, "UNKNOWN_PART", "Use an existing spare part SKU in this branch.", "استخدم رمز قطعة غيار موجودًا في هذا الفرع.");
            }
            UUID storeId = storeCode == null ? null : storeIds.get(storeCode);
            if (storeCode != null && storeId == null) {
                review.add(STORE, "UNKNOWN_STORE", "Use an existing store code in this branch.", "استخدم رمز مخزن موجودًا في هذا الفرع.");
            }
            if (partId != null && storeId != null && bin != null) {
                review.key = new BalanceKey(partId, storeId, bin);
                if (balances.contains(review.key)) {
                    review.add(BIN, "ALREADY_EXISTS", "This part already has a balance in this store and bin.",
                        "يوجد رصيد مسجل لهذه القطعة في هذا المخزن وهذه الخانة.");
                }
                Review previous = seen.putIfAbsent(review.key, review);
                if (previous != null) {
                    review.duplicate(previous.row.row());
                    if (previous.issues.stream().noneMatch(issue -> "DUPLICATE_IN_FILE".equals(issue.code()))) {
                        previous.duplicate(row.row());
                    }
                }
            }
            review.readAmounts(currency);
            review.readDate(today);
            review.notes = review.text(NOTES, 2_000);
        }
        return reviews;
    }

    private static Set<String> codes(List<InputRow> rows, String field, int length) {
        return rows.stream().map(row -> row.value(field)).filter(value -> value != null && value.length() <= length)
            .map(value -> value.toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
    }

    private Map<String, UUID> lookup(WorkshopScope scope, Set<String> codes, String query) {
        if (codes.isEmpty()) return Map.of();
        return store.list(scope, query, "codes", codes).stream().collect(Collectors.toMap(
            row -> (String) row.get("code"), row -> (UUID) row.get("id")));
    }

    private Set<BalanceKey> balances(WorkshopScope scope, Map<String, UUID> partIds, Map<String, UUID> storeIds, Set<String> bins) {
        if (partIds.isEmpty() || storeIds.isEmpty() || bins.isEmpty()) return Set.of();
        return store.list(scope, """
            SELECT part_id,store_id,bin FROM fleet_stock_balances WHERE tenant_id=:tenant AND branch_id=:branch
                AND part_id IN (:parts) AND store_id IN (:stores) AND bin IN (:bins)
            """, "parts", partIds.values(), "stores", storeIds.values(), "bins", bins).stream()
            .map(row -> new BalanceKey((UUID) row.get("partId"), (UUID) row.get("storeId"), (String) row.get("bin")))
            .collect(Collectors.toSet());
    }

    private record BalanceKey(UUID partId, UUID storeId, String bin) { }

    private static final class Review {
        private final InputRow row;
        private final boolean arabic;
        private final List<Issue> issues = new ArrayList<>();
        private BalanceKey key;
        private String reference;
        private String summary;
        private String notes;
        private BigDecimal quantity;
        private BigDecimal cost;
        private LocalDate date;

        private Review(InputRow row, boolean arabic) {
            this.row = row;
            this.arabic = arabic;
        }

        private void add(String field, String code, String english, String translated) {
            issues.add(row.issue(field, code, arabic ? translated : english));
        }

        private void duplicate(int otherRow) {
            add(BIN, "DUPLICATE_IN_FILE", "This part, store and bin also appear on row " + otherRow + ".",
                "تظهر هذه القطعة مع المخزن والخانة نفسيهما في الصف " + otherRow + ".");
        }

        private String code(String field, int max) {
            String value = text(field, max);
            if (value == null) return null;
            String code = value.toUpperCase(Locale.ROOT);
            if (code.length() <= max) return code;
            tooLong(field, max);
            return null;
        }

        private String text(String field, int max) {
            String value = row.value(field);
            if (value == null && REQUIRED.contains(field)) required(field);
            if (value == null || value.length() <= max) return value;
            tooLong(field, max);
            return null;
        }

        private void tooLong(String field, int max) {
            add(field, "TOO_LONG", "Enter up to " + max + " characters.", "أدخل " + max + " حرفًا كحد أقصى.");
        }

        private void required(String field) {
            add(field, "REQUIRED", "Enter a value for this field.", "أدخل قيمة لهذا الحقل.");
        }

        private BigDecimal number(String field, int integer, int fraction, boolean allowZero, String english, String translated) {
            String value = row.value(field);
            if (value == null) {
                required(field);
                return null;
            }
            if (value.length() <= 40 && DECIMAL.matcher(value).matches()) {
                BigDecimal parsed = new BigDecimal(value).stripTrailingZeros();
                if (parsed.signum() >= (allowZero ? 0 : 1) && parsed.scale() <= fraction && parsed.precision() - parsed.scale() <= integer) {
                    return parsed;
                }
            }
            add(field, "INVALID_NUMBER", english, translated);
            return null;
        }

        private void readAmounts(String currency) {
            quantity = number(QUANTITY, 13, 3, false, "Enter a quantity above zero using up to 13 whole digits and 3 decimal places.",
                "أدخل كمية أكبر من صفر بما يصل إلى ١٣ رقمًا صحيحًا و٣ منازل عشرية.");
            cost = number(COST, 12, 4, true, "Enter a non-negative unit cost using up to 12 whole digits and 4 decimal places.",
                "أدخل تكلفة وحدة غير سالبة بما يصل إلى ١٢ رقمًا صحيحًا و٤ منازل عشرية.");
            if (quantity == null || cost == null) return;
            try {
                var amount = SparePartsService.value(quantity, cost);
                summary = quantity.toPlainString() + " × " + currency + " " + cost.toPlainString() + " = " + currency + " " + amount.toPlainString();
            } catch (ResponseStatusException tooLarge) {
                add(COST, "VALUE_TOO_LARGE", "The total opening stock value is too large.", "إجمالي قيمة الرصيد الافتتاحي أكبر من الحد المسموح.");
            }
        }

        private void readDate(LocalDate today) {
            String value = row.value(DATE);
            if (value == null) {
                date = today;
                return;
            }
            try {
                date = LocalDate.parse(value);
                if (date.getYear() < 1 || date.getYear() > 9999) throw new DateTimeParseException("Year out of range", value, 0);
            } catch (DateTimeParseException invalid) {
                add(DATE, "INVALID_DATE", "Enter a date in YYYY-MM-DD format.", "أدخل التاريخ بصيغة YYYY-MM-DD.");
                return;
            }
            if (date.isAfter(today)) {
                add(DATE, "FUTURE_DATE", "Use the branch business date or an earlier date.", "استخدم تاريخ العمل في الفرع أو تاريخًا أسبق.");
            }
        }

        private Row result() {
            return new Row(SHEET, row.row(), reference, summary, List.copyOf(issues));
        }
    }
}
