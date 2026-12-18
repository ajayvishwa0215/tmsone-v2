package com.tmsone.platform.projects;

import static com.tmsone.platform.projects.ProjectStore.JSON;

import com.tmsone.platform.shared.ExcelImport;
import com.tmsone.platform.shared.ExcelImport.Created;
import com.tmsone.platform.shared.ExcelImport.InputRow;
import com.tmsone.platform.shared.ExcelImport.Issue;
import com.tmsone.platform.shared.ExcelImport.Report;
import com.tmsone.platform.shared.ExcelImport.Row;
import com.tmsone.platform.shared.ExcelImport.TemplateSheet;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;

@Service
class ProjectExcelImport {
    private static final String PROJECTS = "Projects";
    private static final String MATERIALS = "Materials";
    private static final String CONTAINERS = "Containers";
    private static final String KEY = "project_key";

    private static final List<String> PROJECT_REQUIRED =
        List.of(KEY,"name","project_type","customer_code","booking_date","start_date");
    private static final List<String> PROJECT_OPTIONAL = List.of(
        "end_date","contract_code","quotation_reference","department","salesperson","quantity","unit","weight_tonnes",
        "container_required","be_code","bl_code","voyage","vessel","berthing_date","demurrage_free_days");
    private static final List<String> MATERIAL_REQUIRED = List.of(KEY,"price_basis","unit","quantity");
    private static final List<String> MATERIAL_OPTIONAL = List.of(
        "description","commodity_code","lane_code","material_type","material_subtype","weight_tonnes",
        "standard_unit_price","buy_unit_price","sell_unit_price");
    private static final List<String> CONTAINER_REQUIRED = List.of(KEY,"seal_number");
    private static final List<String> CONTAINER_OPTIONAL =
        List.of("container_code","container_number","size_ft","container_type","commodity");

    private static final int MAX_PROJECTS = 100;
    private static final int MAX_MATERIALS_PER_PROJECT = 100;
    private static final int MAX_CONTAINERS_PER_PROJECT = 500;

    private final ProjectStore store;
    private final ProjectService projects;
    private final Validator validator;

    ProjectExcelImport(ProjectStore store, ProjectService projects, Validator validator) {
        this.store = store;
        this.projects = projects;
        this.validator = validator;
    }

    ResponseEntity<byte[]> template(boolean arabic) {
        String exampleKey = "SAMPLE-PRJ-001";
        String cargo = arabic ? "قطع غيار معبأة" : "Packed spare parts";
        return ExcelImport.template("tmsOne.ai-project-import-template.xlsx",arabic,List.of(
            new TemplateSheet(PROJECTS,headers(PROJECT_REQUIRED,PROJECT_OPTIONAL),Map.ofEntries(
                Map.entry(KEY,exampleKey),
                Map.entry("name",arabic ? "نقل حاوية من جبل علي إلى القوز" : "Jebel Ali to Al Quoz container delivery"),
                Map.entry("project_type","STANDARD"),
                Map.entry("customer_code","SAMPLE-CUSTOMER"),
                Map.entry("booking_date","2027-01-05"),
                Map.entry("start_date","2027-01-06"),
                Map.entry("end_date","2027-01-06"),
                Map.entry("quotation_reference","SAMPLE-QUOTE-001"),
                Map.entry("quantity","1"),
                Map.entry("unit","CONTAINER"),
                Map.entry("weight_tonnes","6.5"),
                Map.entry("container_required","TRUE")
            )),
            new TemplateSheet(MATERIALS,headers(MATERIAL_REQUIRED,MATERIAL_OPTIONAL),Map.of(
                KEY,exampleKey,"price_basis","PER_TRIP","unit","CONTAINER","quantity","1",
                "description",cargo,"weight_tonnes","6.5","buy_unit_price","380.00","sell_unit_price","820.00"
            )),
            new TemplateSheet(CONTAINERS,headers(CONTAINER_REQUIRED,CONTAINER_OPTIONAL),Map.of(
                KEY,exampleKey,"seal_number","SAMPLE-SEAL-001","container_number","DEMU0000016",
                "size_ft","20","container_type","DRY","commodity",cargo
            ))
        ),arabic ? List.of(
            "استخدم صفًا واحدًا لكل مشروع في ورقة Projects. أدخل project_key فريدًا وثابتًا لكل مشروع، واستخدم المفتاح ذاته في أوراق المواد والحاويات.",
            "اترك صف العناوين كما هو. اكتب التواريخ بصيغة YYYY-MM-DD، واستخدم رموز العملاء والبيانات الرئيسية للفرع المحدد.",
            "قيم project_type هي STANDARD أو CONTRACTUAL أو ADHOC. استخدم TRUE أو FALSE لحقل container_required.",
            "أدخل وصف المادة أو رمز السلعة. للحاوية، استخدم رمز سجل الحاوية أو أدخل رقمها وحجمها، وأدخل رقم الختم في الحالتين.",
            "تنشئ العملية مشاريع مجدولة بعد التحقق. يسمح الملف بما يصل إلى 100 مشروع، و100 مادة و500 حاوية لكل مشروع."
        ) : List.of(
            "Enter one project per row in Projects. Use a unique, stable project_key and repeat it on related Materials and Containers rows.",
            "Keep the sheet names and headers. Enter dates as YYYY-MM-DD and use customer and master codes from the selected branch.",
            "Use STANDARD, CONTRACTUAL or ADHOC for project_type. Enter TRUE or FALSE for container_required.",
            "Enter a description or commodity code for materials. For containers, use a saved container code or enter its number and size. Always include the seal number.",
            "Validated projects are created as Scheduled. Maximum 100 projects per file and 100 materials and 500 containers per project."
        ));
    }

    @Transactional(readOnly = true)
    public Report review(ProjectStore.Scope scope, MultipartFile file, boolean arabic) {
        try {
            return validate(scope,read(file),arabic).report(List.of());
        } catch (ExcelImport.Problem problem) {
            return Report.rejected(problem.code());
        }
    }

    @Transactional
    public Report commit(ProjectStore.Scope scope, MultipartFile file, boolean arabic) {
        Workbook workbook;
        try {
            workbook = read(file);
        } catch (ExcelImport.Problem problem) {
            return Report.rejected(problem.code());
        }
        store.lockBranch(scope);
        var result = validate(scope,workbook,arabic);
        if (result.hasErrors()) return result.report(List.of());
        List<Created> created = new ArrayList<>();
        for (var item : result.projects()) {
            var saved = projects.importProject(scope,item.input(),item.key());
            created.add(new Created((UUID)saved.get("id"),(String)saved.get("reference")));
        }
        return result.report(created);
    }

    private static Workbook read(MultipartFile file) {
        var book = ExcelImport.read(file);
        book.requireSheets(Set.of(PROJECTS,MATERIALS,CONTAINERS));
        return new Workbook(book.rows(PROJECTS,Set.copyOf(PROJECT_REQUIRED),Set.copyOf(PROJECT_OPTIONAL)),
            book.has(MATERIALS) ? book.rows(MATERIALS,Set.copyOf(MATERIAL_REQUIRED),Set.copyOf(MATERIAL_OPTIONAL)) : List.of(),
            book.has(CONTAINERS) ? book.rows(CONTAINERS,Set.copyOf(CONTAINER_REQUIRED),Set.copyOf(CONTAINER_OPTIONAL)) : List.of());
    }

    private Validation validate(ProjectStore.Scope scope, Workbook workbook, boolean arabic) {
        if (workbook.projects().isEmpty()) return new Validation("EMPTY_FILE",List.of(),List.of());
        if (workbook.projects().size()>MAX_PROJECTS) return new Validation("ROW_LIMIT",List.of(),List.of());

        var catalog = loadCatalog(scope,workbook);
        var knownKeys = existingKeys(scope,codes(workbook.projects(),KEY));
        var headers = new LinkedHashMap<String,Review>();
        List<Review> projectRows = new ArrayList<>();
        List<Review> rows = new ArrayList<>();
        for (var source : workbook.projects()) {
            Review row = new Review(source,arabic,source.value("name"));
            projectRows.add(row);
            rows.add(row);
            String key = projectKey(row);
            if (key==null) continue;
            Review previous = headers.putIfAbsent(key,row);
            if (previous!=null) {
                previous.add(KEY,"DUPLICATE_IN_FILE","Use a different key for each project in this workbook.",
                    "استخدم مفتاحًا مختلفًا لكل مشروع في هذا الملف.");
                row.add(KEY,"DUPLICATE_IN_FILE","Use a different key for each project in this workbook.",
                    "استخدم مفتاحًا مختلفًا لكل مشروع في هذا الملف.");
            }
        }

        var materials = new HashMap<String,List<ProjectInputs.Material>>();
        for (var source : workbook.materials()) {
            String summary = first(source.value("description"),source.value("commodity_code"));
            Review row = new Review(source,arabic,summary);
            rows.add(row);
            String key = childProjectKey(row,headers);
            var input = material(row,catalog);
            if (key==null) continue;
            List<ProjectInputs.Material> items = materials.computeIfAbsent(key,ignored -> new ArrayList<>());
            if (items.size()>=MAX_MATERIALS_PER_PROJECT) {
                row.add(KEY,"ROW_LIMIT","A project can include up to 100 materials.","يمكن أن يتضمن المشروع حتى 100 مادة.");
            } else {
                items.add(input);
            }
        }

        var containers = new HashMap<String,List<ProjectInputs.Container>>();
        var manifestNumbers = new HashMap<String,Map<String,Review>>();
        for (var source : workbook.containers()) {
            Review row = new Review(source,arabic,first(source.value("container_number"),source.value("container_code")));
            rows.add(row);
            String key = childProjectKey(row,headers);
            var input = container(row,catalog);
            if (key==null) continue;
            if (input.containerNumber()!=null) {
                var numbers = manifestNumbers.computeIfAbsent(key,ignored -> new HashMap<>());
                Review previous = numbers.putIfAbsent(input.containerNumber(),row);
                if (previous!=null) {
                    duplicateContainer(previous);
                    duplicateContainer(row);
                }
            }
            List<ProjectInputs.Container> manifest = containers.computeIfAbsent(key,ignored -> new ArrayList<>());
            if (manifest.size()>=MAX_CONTAINERS_PER_PROJECT) {
                row.add(KEY,"ROW_LIMIT","A project can include up to 500 containers.","يمكن أن يتضمن المشروع حتى 500 حاوية.");
            } else {
                manifest.add(input);
            }
        }

        List<Prepared> prepared = new ArrayList<>();
        for (var row : projectRows) {
            String key = code(row.value(KEY));
            String childKey = key==null ? "" : key;
            var input = project(row,catalog,materials.getOrDefault(childKey,List.of()),containers.getOrDefault(childKey,List.of()));
            String original = knownKeys.get(new SourceKey(input.customerId(),key));
            if (original!=null) {
                row.add(KEY,"ALREADY_EXISTS","Project key is already imported as " + original + ".",
                    "سبق استيراد مفتاح المشروع بالمرجع " + original + ".");
            }
            if (key!=null && headers.get(key)==row) prepared.add(new Prepared(key,input));
        }
        return new Validation(null,rows.stream().map(Review::result).toList(),prepared);
    }

    private ProjectInputs.Project project(Review row, Catalog catalog, List<ProjectInputs.Material> materials,
            List<ProjectInputs.Container> containers) {
        UUID customer = catalog.customers().get(code(row.value("customer_code")));
        if (customer==null && row.value("customer_code")!=null) {
            row.add("customer_code","UNKNOWN_CUSTOMER","Use an active customer code for this branch.",
                "استخدم رمز عميل نشطًا في الفرع المحدد.");
        }
        String contractCode = code(row.value("contract_code"));
        Contract contract = contractCode==null ? null : catalog.contracts().get(contractCode);
        if (contractCode!=null && (contract==null || !contract.customer().equals(customer))) {
            row.add("contract_code","UNKNOWN_CONTRACT","Use a contract code for this customer and branch.",
                "استخدم رمز عقد للعميل والفرع المحددين.");
        }
        LocalDate booking = row.date("booking_date");
        LocalDate start = row.date("start_date");
        LocalDate end = row.date("end_date");
        if (start!=null && end!=null && end.isBefore(start)) {
            row.add("end_date","INVALID_DATE_RANGE","End date must be on or after start date.",
                "يجب أن يوافق تاريخ الانتهاء تاريخ البدء أو يليه.");
        }
        var input = new ProjectInputs.Project(null,row.value("name"),code(row.value("project_type")),customer,
            contract==null ? null : contract.id(),row.value("quotation_reference"),"SCHEDULED",booking,start,end,
            row.value("department"),row.value("salesperson"),null,row.value("be_code"),row.value("bl_code"),row.value("voyage"),
            row.value("vessel"),row.date("berthing_date"),row.integer("demurrage_free_days"),row.decimal("quantity"),
            code(row.value("unit")),row.decimal("weight_tonnes"),false,row.flag("container_required"),
            materials,containers,null,null);
        validateInput(row,input,Map.of("customerId","customer_code"),Set.of("materials","containers"));
        return input;
    }

    private ProjectInputs.Material material(Review row, Catalog catalog) {
        var commodity = findMaster(row,"commodity_code",catalog.commodities());
        var lane = findMaster(row,"lane_code",catalog.lanes());
        if (commodity==null && row.value("description")==null && row.value("commodity_code")==null) {
            row.add("description","REQUIRED","Enter a description or a commodity code.",
                "أدخل وصف المادة أو رمز السلعة.");
        }
        String basis = code(row.value("price_basis"));
        String unit = code(row.value("unit"));
        if ("PER_PALLET".equals(basis) && unit!=null && !"PALLET".equals(unit)) {
            row.add("unit","INVALID_VALUE","Use PALLET for per-pallet pricing.","استخدم PALLET للتسعير لكل منصة.");
        }
        var input = new ProjectInputs.Material(null,lane==null ? null : lane.id(),commodity==null ? null : commodity.id(),
            row.value("description"),row.value("material_type"),row.value("material_subtype"),basis,unit,row.decimal("quantity"),
            row.decimal("weight_tonnes"),row.decimal("standard_unit_price"),row.decimal("buy_unit_price"),row.decimal("sell_unit_price"),null);
        validateInput(row,input,Map.of(),Set.of());
        return input;
    }

    private ProjectInputs.Container container(Review row, Catalog catalog) {
        var master = findMaster(row,"container_code",catalog.containers());
        String entered = code(row.value("container_number"));
        String number = entered==null && master!=null ? code(row.value("container_code")) : entered;
        if (master!=null && !number.equals(code(row.value("container_code")))) {
            row.add("container_number","INVALID_VALUE","Container number must match the selected container code.",
                "يجب أن يطابق رقم الحاوية رمز الحاوية المحدد.");
        }
        Integer size = row.integer("size_ft");
        if (size==null && row.value("size_ft")==null && master!=null && master.details().path("sizeFt").isIntegralNumber()) {
            size = master.details().path("sizeFt").asInt();
        }
        String type = first(row.value("container_type"),master==null ? null : master.details().path("containerType").asText(null));
        if (number==null) row.required("container_number");
        if (size==null) row.required("size_ft");
        if (master!=null && row.value("size_ft")!=null && size!=null && master.details().path("sizeFt").isIntegralNumber()
                && size!=master.details().path("sizeFt").asInt()) {
            row.add("size_ft","INVALID_VALUE","The size does not match the container master.",
                "لا يتطابق الحجم مع سجل الحاوية.");
        }
        var input = new ProjectInputs.Container(null,master==null ? null : master.id(),number,row.value("seal_number"),
            size,type,row.value("commodity"));
        validateInput(row,input,Map.of(),Set.of());
        return input;
    }

    private static void duplicateContainer(Review row) {
        String field = row.value("container_number")==null ? "container_code" : "container_number";
        row.add(field,"DUPLICATE_IN_FILE","Use each container number once per project.","استخدم كل رقم حاوية مرة واحدة لكل مشروع.");
    }

    private static String childProjectKey(Review row, Map<String,Review> headers) {
        String key = projectKey(row);
        if (key!=null && !headers.containsKey(key)) {
            row.add(KEY,"UNKNOWN_PROJECT","Use a key from the Projects sheet.","استخدم مفتاحًا من ورقة Projects.");
            return null;
        }
        return key;
    }

    private static String projectKey(Review row) {
        String key = code(row.value(KEY));
        if (key==null) {
            row.required(KEY);
        } else if (key.length()<=120) {
            return key;
        } else {
            row.add(KEY,"TOO_LONG","Use a project key of up to 120 characters.","استخدم مفتاح مشروع لا يتجاوز 120 حرفًا.");
        }
        return null;
    }

    private static Master findMaster(Review row,String field,Map<String,Master> entries) {
        String code = code(row.value(field));
        if (code==null) return null;
        Master result = entries.get(code);
        if (result==null) {
            row.add(field,"UNKNOWN_MASTER","Use an active master code for this branch.","استخدم رمز بيانات رئيسية نشطًا في الفرع المحدد.");
        }
        return result;
    }

    private <T> void validateInput(Review row,T input,Map<String,String> aliases,Set<String> nested) {
        validator.validate(input).stream()
            .sorted(java.util.Comparator.comparing(violation -> violation.getPropertyPath().toString()))
            .forEach(violation -> {
                String property = violation.getPropertyPath().toString();
                if (nested.stream().anyMatch(name -> property.equals(name) || property.startsWith(name + "["))) return;
                String field = aliases.getOrDefault(property,property.replaceAll("([A-Z])","_$1").toLowerCase(Locale.ROOT));
                switch (violation.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName()) {
                    case "NotNull","NotBlank" -> row.required(field);
                    case "Size" -> row.add(field,"TOO_LONG","Shorten the value.","اختصر القيمة.");
                    case "Min","Max","Digits","DecimalMin" -> row.add(field,"NUMBER_OUT_OF_RANGE",
                        "Check the permitted numeric range and precision.","تحقق من النطاق المسموح ودقة الرقم.");
                    default -> row.add(field,"INVALID_VALUE","Use a supported value.","استخدم قيمة معتمدة.");
                }
            });
    }

    private Catalog loadCatalog(ProjectStore.Scope scope, Workbook workbook) {
        var customers = new HashMap<String,UUID>();
        var customerCodes = codes(workbook.projects(),"customer_code");
        if (!customerCodes.isEmpty()) store.rows("""
            SELECT code,id FROM transport_customers WHERE tenant_id=:tenant AND branch_id=:branch
                AND active AND upper(code) IN (:codes)
            """,scope.params().addValue("codes",customerCodes))
            .forEach(row -> customers.put(code((String)row.get("code")),(UUID)row.get("id")));
        var contracts = new HashMap<String,Contract>();
        var contractCodes = codes(workbook.projects(),"contract_code");
        if (!contractCodes.isEmpty()) store.rows("""
            SELECT code,id,customer_id FROM commercial_contracts WHERE tenant_id=:tenant AND branch_id=:branch
                AND upper(code) IN (:codes)
            """,scope.params().addValue("codes",contractCodes))
            .forEach(row -> contracts.put(code((String)row.get("code")),new Contract((UUID)row.get("id"),(UUID)row.get("customer_id"))));
        return new Catalog(customers,contracts,
            masters(scope,"LANE",codes(workbook.materials(),"lane_code")),
            masters(scope,"COMMODITY",codes(workbook.materials(),"commodity_code")),
            masters(scope,"CONTAINER",codes(workbook.containers(),"container_code")));
    }

    private Map<String,Master> masters(ProjectStore.Scope scope,String kind,Set<String> codes) {
        var result = new HashMap<String,Master>();
        if (!codes.isEmpty()) store.rows("""
            SELECT id,code,details::text AS details FROM master_data_records WHERE tenant_id=:tenant AND branch_id=:branch
                AND kind=:kind AND active AND code IN (:codes)
            """,scope.params().addValue("kind",kind).addValue("codes",codes))
            .forEach(row -> result.put((String)row.get("code"),new Master((UUID)row.get("id"),JSON.readTree((String)row.get("details")))));
        return result;
    }

    private Map<SourceKey,String> existingKeys(ProjectStore.Scope scope,Set<String> keys) {
        var result = new HashMap<SourceKey,String>();
        if (!keys.isEmpty()) store.rows("""
            SELECT customer_id,reference,details->>'excelImportKey' AS import_key
            FROM transport_projects WHERE tenant_id=:tenant AND branch_id=:branch AND details->>'excelImportKey' IN (:keys)
            """,scope.params().addValue("keys",keys))
            .forEach(row -> result.put(new SourceKey((UUID)row.get("customer_id"),(String)row.get("import_key")),(String)row.get("reference")));
        return result;
    }

    private static Set<String> codes(List<InputRow> rows,String field) {
        Set<String> result = new HashSet<>();
        rows.forEach(row -> {
            String value = code(row.value(field));
            if (value!=null) result.add(value);
        });
        return result;
    }

    private static List<String> headers(List<String> required,List<String> optional) {
        return Stream.concat(required.stream(),optional.stream()).toList();
    }

    private static String code(String value) {
        return value==null || value.isBlank() ? null : value.strip().toUpperCase(Locale.ROOT);
    }

    private static <T> T first(T a,T b) {
        return a==null ? b : a;
    }

    private static final class Review {
        private final InputRow row;
        private final boolean arabic;
        private final String summary;
        private final Map<String,Issue> issues = new LinkedHashMap<>();

        Review(InputRow row, boolean arabic, String summary) {
            this.row = row;
            this.arabic = arabic;
            this.summary = limitPreview(summary);
        }

        String value(String field) {
            String value = row.value(field);
            return value==null || value.isBlank() ? null : value.strip();
        }

        void add(String field,String code,String english,String arabicMessage) {
            issues.putIfAbsent(field,row.issue(field,code,arabic ? arabicMessage : english));
        }

        void required(String field) {
            add(field,"REQUIRED","Enter a value.","أدخل قيمة.");
        }

        LocalDate date(String field) {
            String value = value(field);
            if (value==null) return null;
            try {
                if (value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
                    LocalDate date = LocalDate.parse(value);
                    if (date.getYear()>0) return date;
                }
            } catch (DateTimeParseException ignored) { }
            add(field,"INVALID_DATE","Use YYYY-MM-DD for the date.","استخدم YYYY-MM-DD للتاريخ.");
            return null;
        }

        BigDecimal decimal(String field) {
            String value = value(field);
            if (value==null) return null;
            if (value.length()<=24 && value.matches("-?[0-9]+(\\.[0-9]+)?")) return new BigDecimal(value);
            add(field,"INVALID_NUMBER","Enter a number without separators or currency symbols.",
                "أدخل رقمًا بدون فواصل أو رموز العملة.");
            return null;
        }

        Integer integer(String field) {
            BigDecimal value = decimal(field);
            if (value==null) return null;
            try {
                return value.intValueExact();
            } catch (ArithmeticException ignored) {
                add(field,"INVALID_NUMBER","Enter a whole number.","أدخل عددًا صحيحًا.");
                return null;
            }
        }

        boolean flag(String field) {
            String value = code(value(field));
            if (value==null || Set.of("FALSE","NO","0").contains(value)) return false;
            if (Set.of("TRUE","YES","1").contains(value)) return true;
            add(field,"INVALID_VALUE","Use TRUE or FALSE.","استخدم TRUE أو FALSE.");
            return false;
        }

        Row result() {
            return new Row(row.sheet(),row.row(),limitPreview(value(KEY)),summary,List.copyOf(issues.values()));
        }

        private static String limitPreview(String value) {
            if (value==null || value.length()<=240) return value;
            return value.substring(0,Character.isHighSurrogate(value.charAt(239)) ? 239 : 240);
        }
    }

    private record Workbook(List<InputRow> projects,List<InputRow> materials,List<InputRow> containers) { }
    private record SourceKey(UUID customer,String key) { }
    private record Contract(UUID id,UUID customer) { }
    private record Master(UUID id,JsonNode details) { }
    private record Catalog(Map<String,UUID> customers,Map<String,Contract> contracts,Map<String,Master> lanes,
        Map<String,Master> commodities,Map<String,Master> containers) { }
    private record Prepared(String key,ProjectInputs.Project input) { }

    private record Validation(String fileIssue,List<Row> rows,List<Prepared> projects) {
        boolean hasErrors() {
            return fileIssue!=null || rows.stream().flatMap(row -> row.issues().stream()).anyMatch(issue -> "ERROR".equals(issue.severity()));
        }

        Report report(List<Created> created) {
            return new Report(fileIssue,rows,created);
        }
    }
}
