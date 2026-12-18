package com.tmsone.platform.transport;

import com.tmsone.platform.master.MasterCatalog;
import com.tmsone.platform.master.MasterCatalog.Entry;
import com.tmsone.platform.shared.CsvRecords;
import com.tmsone.platform.shared.ExcelImport;
import com.tmsone.platform.transport.TransportInputs.MasterLinks;
import com.tmsone.platform.transport.TransportInputs.OrderInput;
import jakarta.validation.Validator;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
class TransportOrderImport {
    private static final List<String> REQUIRED = List.of("customer_code", "customer_reference", "pickup_location", "delivery_location",
        "pickup_at", "cargo_description", "quantity", "unit", "weight_tonnes", "equipment", "service_type", "rate");
    private static final List<String> OPTIONAL = List.of("delivery_at", "priority", "pickup_contact", "delivery_contact", "instructions",
        "pickup_location_code", "delivery_location_code", "lane_code", "consignee_code", "commodity_code",
        "handling_unit_code", "milestone_template_code");
    private static final Map<String,String> MASTER_KINDS = Map.of(
        "pickup_location_code", "LOCATION", "delivery_location_code", "LOCATION", "lane_code", "LANE",
        "consignee_code", "CONSIGNEE", "commodity_code", "COMMODITY", "handling_unit_code", "HANDLING_UNIT",
        "milestone_template_code", "MILESTONE_TEMPLATE");
    private static final Set<String> UNITS = Set.of("PALLET", "BOX", "PIECE", "TONNE", "KG", "CONTAINER", "LOAD");
    private static final long MAX_BYTES = 512 * 1024;
    private static final int MAX_ROWS = 100;
    private static final String SHEET = "Orders";
    private final JdbcTemplate jdbc;
    private final TransportCatalog catalog;
    private final TransportStore store;
    private final Validator validator;
    private final MasterCatalog masters;

    TransportOrderImport(JdbcTemplate jdbc, TransportCatalog catalog, TransportStore store, Validator validator, MasterCatalog masters) {
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.store = store;
        this.validator = validator;
        this.masters = masters;
    }

    Report review(TransportScope scope, MultipartFile file) {
        return readCsv(scope, file).report(List.of());
    }

    @Transactional
    public Report createDrafts(TransportScope scope, MultipartFile file) {
        // Order creation uses this same branch lock. Recheck references before inserting anything.
        store.lockBranch(scope);
        Validation result = readCsv(scope, file);
        return result.report(createDrafts(scope,result));
    }

    ResponseEntity<byte[]> excelTemplate(boolean arabic) {
        List<String> headers = Stream.concat(REQUIRED.stream(),OPTIONAL.stream()).toList();
        var example = Map.ofEntries(
            Map.entry("customer_code", "EXAMPLE-CUSTOMER"),
            Map.entry("customer_reference", "EXAMPLE-ORD-001"),
            Map.entry("pickup_location", arabic ? "مستودع جبل علي" : "Jebel Ali Warehouse"),
            Map.entry("delivery_location", arabic ? "مركز الاستلام في القوز" : "Al Quoz Receiving Centre"),
            Map.entry("pickup_at", "2026-12-15 08:00"),
            Map.entry("delivery_at", "2026-12-15 11:30"),
            Map.entry("cargo_description", arabic ? "قطع غيار معبأة على منصات" : "Palletised spare parts"),
            Map.entry("quantity", "4"),
            Map.entry("unit", "PALLET"),
            Map.entry("weight_tonnes", "2.40"),
            Map.entry("equipment", "BOX_TRUCK"),
            Map.entry("service_type", "STANDARD"),
            Map.entry("rate", "425.00"),
            Map.entry("priority", "STANDARD"),
            Map.entry("instructions", arabic ? "استخدم بوابة الاستلام رقم ٢." : "Use receiving gate 2.")
        );
        var instructions = arabic ? List.of(
            "في ورقة Orders، أدخل طلباً واحداً في كل صف. اترك عناوين الأعمدة كما هي.",
            "استخدم رمز عميل نشطاً ومرجعاً فريداً لكل عميل. يمكنك ربط مواقع الاستلام والتسليم والمسار والسلعة بالرموز المحفوظة.",
            "اكتب المواعيد بصيغة YYYY-MM-DD HH:mm بتوقيت الفرع. اكتب المبالغ بعملة الفرع والأوزان بالطن.",
            "استخدم مثلاً PALLET للوحدة وBOX_TRUCK للمعدة وSTANDARD للخدمة. يتم إنشاء مسودات بعد اجتياز التحقق.",
            "يمكن رفع حتى 100 طلب في الملف الواحد."
        ) : List.of(
            "Enter one order per row on the Orders sheet. Keep the column headers unchanged.",
            "Use an active customer code and a unique reference for that customer. Use optional codes to link saved sites, lanes and cargo masters.",
            "Use YYYY-MM-DD HH:mm for appointments in the branch time zone. Enter amounts in the branch currency and weights in tonnes.",
            "Example codes: PALLET for unit, BOX_TRUCK for equipment and STANDARD for service. The import creates draft orders.",
            "A workbook can include up to 100 orders."
        );
        return ExcelImport.template("tmsOne.ai-orders-import-template-" + (arabic ? "ar" : "en") + ".xlsx",
            arabic,List.of(new ExcelImport.TemplateSheet(SHEET,headers,example)),instructions);
    }

    ExcelImport.Report reviewExcel(TransportScope scope, MultipartFile file) {
        return importExcel(scope,file,false);
    }

    @Transactional
    public ExcelImport.Report createExcelDrafts(TransportScope scope, MultipartFile file) {
        return importExcel(scope,file,true);
    }

    private ExcelImport.Report importExcel(TransportScope scope, MultipartFile file, boolean commit) {
        List<ExcelImport.InputRow> rows;
        try {
            var book = ExcelImport.read(file);
            book.requireSheets(Set.of(SHEET));
            rows = book.rows(SHEET,Set.copyOf(REQUIRED),Set.copyOf(OPTIONAL));
        } catch (ExcelImport.Problem problem) {
            return ExcelImport.Report.rejected(problem.code());
        }
        if (rows.isEmpty()) return ExcelImport.Report.rejected("EMPTY_FILE");
        if (rows.size() > MAX_ROWS) return ExcelImport.Report.rejected("ROW_LIMIT");
        if (commit) store.lockBranch(scope);
        var result = validate(scope,rows.stream().map(row -> new SourceRow(row.row(),row.values())).toList());
        var review = new ArrayList<ExcelImport.Row>();
        var today = store.localNow(scope).toLocalDate();
        for (int index=0; index<rows.size(); index++) {
            var source = rows.get(index);
            var row = result.rows().get(index).review();
            String route = row.pickupLocation()==null || row.deliveryLocation()==null ? null
                : row.pickupLocation()+" → "+row.deliveryLocation();
            String summary = Stream.of(row.customerName(),route).filter(Objects::nonNull)
                .collect(java.util.stream.Collectors.joining(" · "));
            var issues = new ArrayList<ExcelImport.Issue>();
            row.issues().forEach(issue -> issues.add(source.issue(issue.field(),issue.code(),null)));
            if (row.pickupAt()!=null && row.pickupAt().toLocalDate().isBefore(today))
                issues.add(new ExcelImport.Issue(source.cell("pickup_at"),"pickup_at","PAST_PICKUP",null,"WARNING"));
            review.add(new ExcelImport.Row(source.sheet(),source.row(),row.customerReference(),summary,issues));
        }
        var created = commit ? createDrafts(scope,result).stream()
            .map(item -> new ExcelImport.Created(item.id(),item.reference())).toList() : List.<ExcelImport.Created>of();
        return new ExcelImport.Report(null,review,created);
    }

    private List<Created> createDrafts(TransportScope scope, Validation result) {
        if (result.fileIssue() != null || result.rows().stream().anyMatch(row -> !row.review().issues().isEmpty())) {
            return List.of();
        }
        List<Created> orders = new ArrayList<>();
        for (Prepared row : result.rows()) {
            Map<String, Object> order = catalog.saveOrder(scope, null, row.input());
            orders.add(new Created(row.review().row(), (UUID) order.get("id"), (String) order.get("reference")));
        }
        return orders;
    }

    private Validation readCsv(TransportScope scope, MultipartFile file) {
        if (file.isEmpty() || file.getSize() > MAX_BYTES) return Validation.rejected("FILE_SIZE");
        String content;
        try {
            content = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file.getBytes())).toString();
        } catch (IOException error) {
            return Validation.rejected("INVALID_ENCODING");
        }
        if (content.indexOf('\0') >= 0) return Validation.rejected("INVALID_CSV");
        if (content.startsWith("\uFEFF")) content = content.substring(1);

        List<List<String>> records;
        try {
            records = CsvRecords.parse(content);
        } catch (IllegalArgumentException error) {
            return Validation.rejected("INVALID_CSV");
        }
        if (records.size() < 2 || records.size() > MAX_ROWS + 1) return Validation.rejected("ROW_LIMIT");
        List<String> headers = records.getFirst().stream().map(value -> value.strip().toLowerCase(Locale.ROOT)).toList();
        if (!headers.containsAll(REQUIRED) || headers.size() != new HashSet<>(headers).size()
                || headers.stream().anyMatch(field -> !REQUIRED.contains(field) && !OPTIONAL.contains(field))) {
            return Validation.rejected("INVALID_HEADER");
        }
        var rows = new ArrayList<SourceRow>();
        for (int index = 1; index < records.size(); index++) {
            List<String> cells = records.get(index);
            if (cells.size() != headers.size()) {
                rows.add(new SourceRow(index + 1,null));
                continue;
            }
            Map<String, String> fields = new HashMap<>();
            for (int column = 0; column < headers.size(); column++) {
                String value = cells.get(column).strip();
                if (!value.isEmpty()) fields.put(headers.get(column), value);
            }
            rows.add(new SourceRow(index + 1,fields));
        }
        return validate(scope,rows);
    }

    private Validation validate(TransportScope scope, List<SourceRow> rows) {
        Map<String, Customer> customers = new HashMap<>();
        jdbc.query("SELECT code,id,name FROM transport_customers WHERE tenant_id=? AND branch_id=? AND active", row -> {
            customers.put(token(row.getString("code")), new Customer(row.getObject("id", UUID.class), row.getString("name")));
        }, scope.tenantId(), scope.branchId());
        var branchMasters = new HashMap<MasterKey, Entry>();
        var locations = new HashMap<UUID, Entry>();
        if (rows.stream().anyMatch(row -> row.fields() != null && row.fields().keySet().stream().anyMatch(MASTER_KINDS::containsKey))) {
            masters.list(scope.tenantId(), scope.branchId(), null).stream().filter(Entry::active).forEach(entry -> {
                branchMasters.put(new MasterKey(entry.kind(),entry.code()),entry);
                if ("LOCATION".equals(entry.kind())) locations.put(entry.id(),entry);
            });
        }

        List<Prepared> result = new ArrayList<>();
        Map<Reference, List<FieldIssue>> firstOccurrences = new HashMap<>();
        for (SourceRow row : rows) {
            if (row.fields() == null) {
                result.add(new Prepared(new RowReview(row.number(), null, null, null, null, null, null, null,
                    List.of(new FieldIssue(null, "WRONG_COLUMN_COUNT"))), null));
                continue;
            }
            result.add(validateRow(scope, row.number(), row.fields(), customers, branchMasters, locations, firstOccurrences));
        }
        return new Validation(null, result);
    }

    private Prepared validateRow(TransportScope scope, int number, Map<String, String> fields, Map<String, Customer> customers,
            Map<MasterKey,Entry> branchMasters, Map<UUID,Entry> locations, Map<Reference, List<FieldIssue>> firstOccurrences) {
        List<FieldIssue> issues = new ArrayList<>();
        String code = token(fields.get("customer_code"));
        String reference = fields.get("customer_reference");
        Customer customer = code == null ? null : customers.get(code);
        if (customer == null) issues.add(new FieldIssue("customer_code", code == null ? "REQUIRED" : "UNKNOWN_CUSTOMER"));
        if (reference == null) issues.add(new FieldIssue("customer_reference", "REQUIRED"));

        var selected = new HashMap<String,Entry>();
        MASTER_KINDS.forEach((field,kind) -> {
            String masterCode = token(fields.get(field));
            if (masterCode == null) return;
            Entry entry = branchMasters.get(new MasterKey(kind,masterCode));
            if (entry == null) issues.add(new FieldIssue(field,"UNKNOWN_MASTER"));
            else selected.put(field,entry);
        });
        Entry lane = selected.get("lane_code");
        Entry consignee = selected.get("consignee_code");
        Entry commodity = selected.get("commodity_code");
        Entry origin = selected.get("pickup_location_code");
        Entry destination = selected.get("delivery_location_code");
        if (origin == null) origin = linkedLocation(locations,lane,"originId");
        if (destination == null) destination = linkedLocation(locations,lane,"destinationId");
        if (destination == null) destination = linkedLocation(locations,consignee,"locationId");
        var links = selected.isEmpty() ? null : new MasterLinks(id(origin),id(destination),id(lane),id(consignee),id(commodity),
            id(selected.get("handling_unit_code")),id(selected.get("milestone_template_code")));
        String unit = token(fields.get("unit"));
        if (unit == null && commodity != null) unit = commodity.details().path("unit").asText(null);
        if (unit != null && !UNITS.contains(unit)) issues.add(new FieldIssue("unit", "INVALID_VALUE"));
        LocalDateTime pickup = dateTime(fields, "pickup_at", issues);
        LocalDateTime delivery = dateTime(fields, "delivery_at", issues);
        if (pickup != null && delivery != null && delivery.isBefore(pickup)) {
            issues.add(new FieldIssue("delivery_at", "DELIVERY_BEFORE_PICKUP"));
        }
        var input = new OrderInput(customer == null ? null : customer.id(), reference,
            origin == null ? fields.get("pickup_location") : origin.name(),
            destination == null ? fields.get("delivery_location") : destination.name(), pickup, delivery,
            commodity == null ? fields.get("cargo_description") : commodity.name(), decimal(fields, "quantity", issues),
            unit, decimal(fields, "weight_tonnes", issues), token(fields.get("equipment")), token(fields.get("service_type")),
            decimal(fields, "rate", issues), fields.get("pickup_contact"), fields.get("delivery_contact"), token(fields.get("priority")),
            fields.get("instructions"), "DRAFT", links);
        validateInput(input, issues);
        if (links != null && issues.isEmpty()) {
            try {
                catalog.previewOrderMasters(scope,input,null);
            } catch (ResponseStatusException problem) {
                if (problem.getStatusCode().value() != 400) throw problem;
                issues.add(new FieldIssue(null,"INCOMPATIBLE_MASTERS"));
            }
        }

        if (customer != null && reference != null && reference.length() <= 120) {
            validateReference(scope, customer, reference, issues, firstOccurrences);
        }
        return new Prepared(new RowReview(number, previewText(code), previewText(reference), customer == null ? null : customer.name(),
            previewText(input.pickupLocation()), previewText(input.deliveryLocation()), pickup, input.rate(), issues), input);
    }

    private static Entry linkedLocation(Map<UUID,Entry> locations, Entry entry, String field) {
        if (entry == null) return null;
        String id = entry.details().path(field).asText(null);
        return id == null ? null : locations.get(UUID.fromString(id));
    }

    private static UUID id(Entry entry) { return entry == null ? null : entry.id(); }

    private void validateInput(OrderInput input, List<FieldIssue> issues) {
        Set<String> reported = new HashSet<>();
        issues.forEach(issue -> reported.add(issue.field()));
        validator.validate(input).stream()
            .sorted(Comparator.comparing(violation -> violation.getPropertyPath().toString()))
            .forEach(violation -> {
                String property = violation.getPropertyPath().toString();
                if ("customerId".equals(property)) return;
                String field = property.replaceAll("([A-Z])", "_$1").toLowerCase(Locale.ROOT);
                if (!reported.add(field)) return;
                String code = switch (violation.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName()) {
                    case "NotNull", "NotBlank" -> "REQUIRED";
                    case "Size" -> "TOO_LONG";
                    case "Digits", "DecimalMin" -> "NUMBER_OUT_OF_RANGE";
                    default -> "INVALID_VALUE";
                };
                issues.add(new FieldIssue(field, code));
            });
    }

    private void validateReference(TransportScope scope, Customer customer, String reference, List<FieldIssue> issues,
            Map<Reference, List<FieldIssue>> firstOccurrences) {
        var key = new Reference(customer.id(), reference.toLowerCase(Locale.ROOT));
        List<FieldIssue> previous = firstOccurrences.putIfAbsent(key, issues);
        if (previous != null) {
            var issue = new FieldIssue("customer_reference", "DUPLICATE_IN_FILE");
            if (!previous.contains(issue)) previous.add(issue);
            issues.add(issue);
            return;
        }
        Boolean exists = jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM transport_orders WHERE tenant_id=? AND branch_id=? AND customer_id=?
                AND lower(btrim(customer_reference))=lower(?))
            """, Boolean.class, scope.tenantId(), scope.branchId(), customer.id(), reference);
        if (Boolean.TRUE.equals(exists)) issues.add(new FieldIssue("customer_reference", "ALREADY_EXISTS"));
    }

    private static LocalDateTime dateTime(Map<String, String> fields, String name, List<FieldIssue> issues) {
        String value = fields.get(name);
        if (value == null) return null;
        try {
            if (value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}[T ][0-9]{2}:[0-9]{2}(:[0-9]{2})?")) {
                LocalDateTime result = LocalDateTime.parse(value.replace(' ', 'T'));
                if (result.getYear() > 0) return result;
            }
        } catch (DateTimeParseException ignored) { }
        issues.add(new FieldIssue(name, "INVALID_DATE_TIME"));
        return null;
    }

    private static BigDecimal decimal(Map<String, String> fields, String name, List<FieldIssue> issues) {
        String value = fields.get(name);
        if (value == null) return null;
        if (value.length() <= 24 && value.matches("-?[0-9]+(\\.[0-9]+)?")) return new BigDecimal(value);
        issues.add(new FieldIssue(name, "INVALID_NUMBER"));
        return null;
    }

    private static String token(String value) { return value == null ? null : value.toUpperCase(Locale.ROOT); }

    private static String previewText(String value) {
        return value == null || value.length() <= 240 ? value : value.substring(0, 240);
    }

    record Report(String fileIssue, List<RowReview> rows, List<Created> created) { }
    record RowReview(int row, String customerCode, String customerReference, String customerName, String pickupLocation,
        String deliveryLocation, LocalDateTime pickupAt, BigDecimal rate, List<FieldIssue> issues) { }
    record Created(int row, UUID id, String reference) { }
    record FieldIssue(String field, String code) { }
    private record Customer(UUID id, String name) { }
    private record MasterKey(String kind,String code) { }
    private record Reference(UUID customer, String reference) { }
    private record SourceRow(int number, Map<String,String> fields) { }
    private record Prepared(RowReview review, OrderInput input) { }
    private record Validation(String fileIssue, List<Prepared> rows) {
        static Validation rejected(String fileIssue) { return new Validation(fileIssue, List.of()); }
        Report report(List<Created> created) { return new Report(fileIssue, rows.stream().map(Prepared::review).toList(), created); }
    }
}
