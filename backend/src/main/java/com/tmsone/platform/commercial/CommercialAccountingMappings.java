package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialRateStore.*;

import com.tmsone.platform.master.MasterCatalog;
import com.tmsone.platform.shared.CsvRecords;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
class CommercialAccountingMappings {
    static final String PROVIDERS = "NETSUITE|ZOHO_BOOKS";
    static final String DOCUMENTS = "INVOICE|CREDIT_NOTE|VENDOR_BILL|EXPENSE";
    static final String SOURCES = "CHARGE_CODE|EXPENSE_CODE|CUSTOMER|CARRIER|TAX|DIMENSION";
    static final String TARGETS = "ITEM|ACCOUNT|CUSTOMER|VENDOR|TAX|DIMENSION";
    private static final List<String> HEADERS = List.of("provider","destination","document_type","source_kind",
        "source_code","target_type","external_id","account_id","effective_from","effective_until","active");
    private static final RowMapper<Mapping> MAPPING = (rs,n) -> new Mapping(
        uuid(rs,"id"),rs.getString("provider"),rs.getString("destination"),rs.getString("document_type"),
        rs.getString("source_kind"),rs.getString("source_code"),rs.getString("target_type"),rs.getString("external_id"),
        rs.getString("account_id"),rs.getObject("effective_from",LocalDate.class),
        rs.getObject("effective_until",LocalDate.class),rs.getBoolean("active"));

    private final JdbcTemplate jdbc;
    private final CommercialRateStore branches;
    private final CommercialMasterCodes codes;
    private final MasterCatalog masters;

    CommercialAccountingMappings(JdbcTemplate jdbc, CommercialRateStore branches, CommercialMasterCodes codes, MasterCatalog masters) {
        this.jdbc = jdbc;
        this.branches = branches;
        this.codes = codes;
        this.masters = masters;
    }

    Workspace workspace(UUID tenant, UUID branch, String provider, String destination) {
        return new Workspace(branches.scope(tenant,branch).today(),jdbc.query("""
            SELECT * FROM commercial_accounting_mappings
            WHERE tenant_id=? AND branch_id=?
              AND (CAST(? AS text) IS NULL OR provider=?) AND (CAST(? AS text) IS NULL OR destination=?)
            ORDER BY provider,destination,document_type,source_kind,source_code,effective_from DESC LIMIT 1000
            """,MAPPING,tenant,branch,provider,provider,destination,destination),
            jdbc.query("""
                SELECT id,reference,CASE document_type WHEN 'CREDIT' THEN 'CREDIT_NOTE' ELSE 'INVOICE' END AS type,invoice_on AS date
                FROM commercial_invoices WHERE tenant_id=? AND branch_id=? AND status IN ('ISSUED','CREDITED')
                UNION ALL SELECT id,reference,'VENDOR_BILL',service_on FROM commercial_settlements
                    WHERE tenant_id=? AND branch_id=? AND payee_type='CARRIER' AND status IN ('APPROVED','SETTLED')
                UNION ALL SELECT id,reference,'EXPENSE',incurred_on FROM commercial_cost_actuals WHERE tenant_id=? AND branch_id=?
                ORDER BY date DESC,reference LIMIT 500
                """,(rs,n)->new Candidate(uuid(rs,"id"),rs.getString("reference"),rs.getString("type"),rs.getObject("date",LocalDate.class)),
                tenant,branch,tenant,branch,tenant,branch));
    }

    Map<String,SourceGroup> sourceChoices(UUID tenant, UUID branch, String documentType) {
        if (!matches(documentType,DOCUMENTS)) throw invalid("Choose a supported document type");
        boolean sales = isSales(documentType);
        var groups = new LinkedHashMap<String,SourceGroup>();
        var charges = codes.mappingCharges(tenant,branch,sales);
        for (String kind : SOURCES.split("\\|")) {
            var targetTypes = mappingTargets(kind,sales);
            if (targetTypes.isEmpty()) continue;
            List<SourceChoice> choices = switch (kind) {
                case "CHARGE_CODE" -> charges.stream().map(SourceChoice::fromMaster).toList();
                case "EXPENSE_CODE" -> codes.mappingExpenses(tenant,branch).stream().map(SourceChoice::fromMaster).toList();
                case "CUSTOMER" -> jdbc.query("""
                    SELECT code,name,active FROM transport_customers
                    WHERE tenant_id=? AND branch_id=? ORDER BY active DESC,name,code
                    """,(rs,n) -> new SourceChoice(rs.getString(1),rs.getString(2),null,rs.getBoolean(3)),tenant,branch);
                case "CARRIER" -> jdbc.query("""
                    SELECT code,name,status='ACTIVE' AS active FROM digital_carriers
                    WHERE tenant_id=? AND branch_id=? ORDER BY active DESC,name,code
                    """,(rs,n) -> new SourceChoice(rs.getString(1),rs.getString(2),null,rs.getBoolean(3)),tenant,branch);
                case "TAX" -> taxChoices(tenant,branch,charges);
                default -> configuredCodes(tenant,branch,kind).stream().map(SourceChoice::codeOnly).toList();
            };
            groups.put(kind,new SourceGroup(targetTypes,choices));
        }
        return groups;
    }

    private List<SourceChoice> taxChoices(UUID tenant, UUID branch, List<MasterCatalog.Entry> charges) {
        var choices = new LinkedHashMap<String,SourceChoice>();
        choices.put("STANDARD",new SourceChoice("STANDARD","Standard-rated","خاضع للنسبة الأساسية",true));
        choices.put("ZERO_RATED",new SourceChoice("ZERO_RATED","Zero-rated","خاضع لنسبة الصفر",true));
        masters.list(tenant,branch,"TAX_CATEGORY").forEach(entry -> choices.putIfAbsent(entry.code(),SourceChoice.fromMaster(entry)));
        charges.forEach(entry -> addTaxChoice(choices,entry.details().path("taxCategory").asText()));
        jdbc.queryForList("""
            SELECT DISTINCT charge_master_snapshot->>'taxCategory' AS code FROM commercial_invoice_lines
            WHERE tenant_id=? AND branch_id=? AND charge_master_snapshot->>'taxCategory' IS NOT NULL ORDER BY code
            """,String.class,tenant,branch).forEach(code -> addTaxChoice(choices,code));
        configuredCodes(tenant,branch,"TAX").forEach(code -> addTaxChoice(choices,code));
        return List.copyOf(choices.values());
    }

    private static void addTaxChoice(Map<String,SourceChoice> choices, String code) {
        if (matches(code,"[A-Za-z0-9][A-Za-z0-9_.-]{0,79}")) choices.putIfAbsent(code,SourceChoice.codeOnly(code));
    }

    private List<String> configuredCodes(UUID tenant, UUID branch, String kind) {
        return jdbc.queryForList("""
            SELECT DISTINCT source_code FROM commercial_accounting_mappings
            WHERE tenant_id=? AND branch_id=? AND source_kind=? ORDER BY source_code
            """,String.class,tenant,branch,kind);
    }

    @Transactional
    public Check save(UUID tenant, UUID branch, UUID actor, Input input) {
        return apply(tenant,branch,actor,List.of(new Row(1,input)));
    }

    Check preview(UUID tenant, UUID branch, MultipartFile file) {
        var rows = parse(file);
        return new Check(false,rows.size(),validate(tenant,branch,rows));
    }

    @Transactional
    public Check importRows(UUID tenant, UUID branch, UUID actor, MultipartFile file) {
        return apply(tenant,branch,actor,parse(file));
    }

    private Check apply(UUID tenant, UUID branch, UUID actor, List<Row> rows) {
        var scope = branches.scope(tenant,branch);
        branches.lock(scope);
        var invalid = validate(tenant,branch,rows);
        if (!invalid.isEmpty()) return new Check(false,rows.size(),invalid);
        for (var row:rows) {
            var data=row.input();
            UUID id=jdbc.queryForObject("""
                INSERT INTO commercial_accounting_mappings(tenant_id,branch_id,provider,destination,document_type,source_kind,
                    source_code,target_type,external_id,account_id,effective_from,effective_until,active,updated_by)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                ON CONFLICT(tenant_id,branch_id,provider,destination,document_type,source_kind,source_code,effective_from)
                DO UPDATE SET target_type=EXCLUDED.target_type,external_id=EXCLUDED.external_id,account_id=EXCLUDED.account_id,
                    effective_until=EXCLUDED.effective_until,active=EXCLUDED.active,updated_at=now(),updated_by=EXCLUDED.updated_by
                RETURNING id
                """,UUID.class,tenant,branch,data.provider(),data.destination(),data.documentType(),data.sourceKind(),
                data.sourceCode(),data.targetType(),data.externalId(),clean(data.accountId()),data.effectiveFrom(),
                data.effectiveUntil(),data.active(),actor);
            branches.audit(scope,actor,"commercial.accounting_mapping.updated","commercial_accounting_mapping",id,
                data.provider()+"/"+data.destination()+"/"+data.documentType()+"/"+data.sourceKind()+"/"+data.sourceCode());
        }
        return new Check(true,rows.size(),List.of());
    }

    private List<Issue> validate(UUID tenant, UUID branch,List<Row> rows) {
        var issues=new ArrayList<Issue>();
        var keys=new HashSet<Key>();
        for (var row:rows) {
            var d=row.input();
            String problem=problem(tenant,branch,d);
            if (problem==null && !keys.add(new Key(d.provider(),d.destination(),d.documentType(),d.sourceKind(),d.sourceCode(),d.effectiveFrom())))
                problem="Duplicate mapping version in this file";
            if (problem!=null) issues.add(new Issue(row.number(),problem));
        }
        return List.copyOf(issues);
    }

    private String problem(UUID tenant,UUID branch,Input d) {
        if (!matches(d.provider(),PROVIDERS) || !matches(d.documentType(),DOCUMENTS)
            || !matches(d.sourceKind(),SOURCES) || !matches(d.targetType(),TARGETS))
            return "Choose a supported provider, document type, source kind and target type";
        if (!matches(d.destination(),"[A-Za-z0-9][A-Za-z0-9_.-]{0,79}") || !matches(d.sourceCode(),"[A-Za-z0-9][A-Za-z0-9_.-]{0,79}")
            || !matches(d.externalId(),"[A-Za-z0-9][A-Za-z0-9_.:-]{0,99}")
            || (clean(d.accountId())!=null&&!matches(d.accountId(),"[A-Za-z0-9][A-Za-z0-9_.:-]{0,99}")))
            return "Enter valid destination, source and external IDs";
        if (d.effectiveFrom()==null || d.active()==null || (d.effectiveUntil()!=null && d.effectiveUntil().isBefore(d.effectiveFrom())))
            return "Enter valid effective dates and active status";
        boolean sales=isSales(d.documentType());
        if (!mappingTargets(d.sourceKind(),sales).contains(d.targetType()))
            return "This document type cannot use the selected source and target combination";
        boolean exists=switch (d.sourceKind()) {
            case "CHARGE_CODE" -> codes.mappedCharge(tenant,branch,d.sourceCode(),sales);
            case "EXPENSE_CODE" -> codes.exists(tenant,branch,d.sourceKind(),d.sourceCode());
            case "CUSTOMER" -> entity(tenant,branch,d.sourceCode(),"transport_customers");
            case "CARRIER" -> entity(tenant,branch,d.sourceCode(),"digital_carriers");
            default -> true;
        };
        return exists ? null : "Source code does not exist or cannot be used for this document in this branch";
    }

    private static boolean isSales(String documentType) {
        return "INVOICE".equals(documentType) || "CREDIT_NOTE".equals(documentType);
    }

    private static List<String> mappingTargets(String kind, boolean sales) {
        return switch (kind) {
            case "CHARGE_CODE" -> sales ? List.of("ITEM") : List.of("ITEM","ACCOUNT");
            case "EXPENSE_CODE" -> sales ? List.of() : List.of("ITEM","ACCOUNT");
            case "CUSTOMER" -> sales ? List.of("CUSTOMER") : List.of();
            case "CARRIER" -> sales ? List.of() : List.of("VENDOR");
            case "TAX" -> List.of("TAX");
            default -> List.of("DIMENSION");
        };
    }

    private boolean entity(UUID tenant,UUID branch,String code,String table) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM "+table
            +" WHERE tenant_id=? AND branch_id=? AND code=?)",Boolean.class,tenant,branch,code));
    }

    @Transactional(readOnly=true)
    public ExportCheck validateExport(UUID tenant,UUID branch,ExportInput input) {
        if (!matches(input.destination(),"[A-Za-z0-9][A-Za-z0-9_.-]{0,79}"))
            throw invalid("Enter a valid accounting destination code");
        return switch (input.documentType()) {
            case "INVOICE","CREDIT_NOTE" -> invoice(tenant,branch,input);
            case "VENDOR_BILL" -> vendorBill(tenant,branch,input);
            default -> expense(tenant,branch,input);
        };
    }

    private ExportCheck invoice(UUID tenant,UUID branch,ExportInput input) {
        var document=jdbc.query("""
            SELECT i.reference,i.document_type,i.status,coalesce(i.tax_issue_on,i.invoice_on) AS document_date,
                i.tax_rate,c.code FROM commercial_invoices i
            JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(i.tenant_id,i.branch_id,i.customer_id)
            WHERE i.tenant_id=? AND i.branch_id=? AND i.id=?
            """,(rs,n) -> new Document(rs.getString(1),rs.getString(2),rs.getString(3),rs.getObject(4,LocalDate.class),
                rs.getBigDecimal(5).signum()==0 ? "ZERO_RATED" : "STANDARD",rs.getString(6)),tenant,branch,input.documentId())
            .stream().findFirst().orElseThrow(() -> missing("Invoice"));
        if (!("CREDIT".equals(document.type()) ? "CREDIT_NOTE" : "INVOICE").equals(input.documentType()))
            throw invalid("The selected invoice does not match the document type");
        var checks=new ArrayList<Resolution>();
        checks.add(resolve(tenant,branch,input,document.date(),"CUSTOMER",document.party()));
        var lineCodes=jdbc.query("""
            SELECT DISTINCT charge_code,nullif(tax_snapshot->>'categoryCode','') AS configured_category,
                nullif(charge_master_snapshot->>'taxCategory','') AS legacy_category
            FROM commercial_invoice_lines
            WHERE tenant_id=? AND branch_id=? AND invoice_id=? ORDER BY charge_code
            """,(rs,n) -> new InvoiceLineCodes(rs.getString(1),rs.getString(2),rs.getString(3)),tenant,branch,input.documentId());
        var taxCodes=new java.util.LinkedHashSet<String>();
        if (lineCodes.isEmpty() || lineCodes.stream().anyMatch(line -> line.configuredTax() == null)) taxCodes.add(document.tax());
        for (InvoiceLineCodes line : lineCodes) {
            if (line.configuredTax() != null) taxCodes.add(line.configuredTax());
            else if (line.legacyTax() != null) taxCodes.add(line.legacyTax());
        }
        taxCodes.forEach(code -> checks.add(resolve(tenant,branch,input,document.date(),"TAX",code)));
        lineCodes.stream().map(InvoiceLineCodes::charge).distinct().forEach(code ->
            checks.add(resolve(tenant,branch,input,document.date(),"CHARGE_CODE",code)));
        return result(document,Set.of("ISSUED","CREDITED"),checks);
    }

    private ExportCheck vendorBill(UUID tenant,UUID branch,ExportInput input) {
        var document=jdbc.query("""
            SELECT s.reference,s.status,s.service_on,c.code FROM commercial_settlements s
            LEFT JOIN digital_carriers c ON (c.tenant_id,c.branch_id,c.id)=(s.tenant_id,s.branch_id,s.carrier_id)
            WHERE s.tenant_id=? AND s.branch_id=? AND s.id=? AND s.payee_type='CARRIER'
            """,(rs,n) -> new Document(rs.getString(1),"VENDOR_BILL",rs.getString(2),rs.getObject(3,LocalDate.class),
                null,rs.getString(4)),tenant,branch,input.documentId()).stream().findFirst()
            .orElseThrow(() -> missing("Carrier settlement"));
        return result(document,Set.of("APPROVED","SETTLED"),List.of(
            resolve(tenant,branch,input,document.date(),"CARRIER",document.party()),
            resolve(tenant,branch,input,document.date(),"CHARGE_CODE","CARRIER_HAULAGE")));
    }

    private ExportCheck expense(UUID tenant,UUID branch,ExportInput input) {
        var data=jdbc.query("""
            SELECT reference,incurred_on,coalesce(expense_code,category) AS expense_code
            FROM commercial_cost_actuals WHERE tenant_id=? AND branch_id=? AND id=?
            """,(rs,n) -> new Document(rs.getString(1),"EXPENSE","POSTED",rs.getObject(2,LocalDate.class),
                null,rs.getString(3)),tenant,branch,input.documentId()).stream().findFirst()
            .orElseThrow(() -> missing("Expense"));
        return result(data,Set.of("POSTED"),List.of(resolve(tenant,branch,input,data.date(),"EXPENSE_CODE",data.party())));
    }

    private Resolution resolve(UUID tenant,UUID branch,ExportInput input,LocalDate date,String kind,String code) {
        if (code==null) return new Resolution(kind,"",null);
        var mapping=jdbc.query("""
            SELECT * FROM commercial_accounting_mappings
            WHERE tenant_id=? AND branch_id=? AND provider=? AND destination=? AND document_type=? AND source_kind=?
              AND source_code=? AND effective_from<=? ORDER BY effective_from DESC LIMIT 1
            """,MAPPING,tenant,branch,input.provider(),input.destination(),input.documentType(),kind,code,date)
            .stream().filter(found -> found.active()&&(found.effectiveUntil()==null||!found.effectiveUntil().isBefore(date)))
            .findFirst().orElse(null);
        return new Resolution(kind,code,mapping);
    }

    private static ExportCheck result(Document data,Set<String> allowed,List<Resolution> checks) {
        return new ExportCheck(data.reference(),data.status(),data.date(),allowed.contains(data.status())
            && checks.stream().allMatch(check -> check.mapping()!=null),checks);
    }

    private static List<Row> parse(MultipartFile file) {
        if (file.isEmpty() || file.getSize()>256*1024) throw invalid("Choose a UTF-8 CSV file up to 256 KB");
        try {
            String raw=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file.getBytes())).toString();
            List<List<String>> records=CsvRecords.parse(raw.startsWith("\uFEFF")?raw.substring(1):raw);
            if (records.size()<2||records.size()>501||!HEADERS.equals(records.getFirst().stream().map(String::strip).toList()))
                throw invalid("Use the accounting mapping CSV template and include 1 to 500 rows");
            var rows=new ArrayList<Row>();
            for (int i=1;i<records.size();i++) {
                var v=records.get(i).stream().map(String::strip).toList();
                if (v.size()!=HEADERS.size()) throw invalid("Incorrect number of columns on CSV row "+(i+1));
                LocalDate from=parseDate(v.get(8),i+1);
                LocalDate until=parseDate(v.get(9),i+1);
                Boolean active=switch (v.get(10).toLowerCase(Locale.ROOT)) {
                    case "true" -> true;
                    case "false" -> false;
                    default -> null;
                };
                rows.add(new Row(i+1,new Input(v.get(0),v.get(1),v.get(2),v.get(3),v.get(4),v.get(5),v.get(6),v.get(7),from,until,active)));
            }
            return rows;
        } catch (IOException|IllegalArgumentException error) {
            throw invalid("Could not read mapping file as UTF-8 CSV");
        }
    }

    private static LocalDate parseDate(String text,int row) {
        try { return text.isBlank()?null:LocalDate.parse(text); }
        catch (java.time.format.DateTimeParseException error) { throw invalid("Use YYYY-MM-DD on CSV row "+row); }
    }

    private static boolean matches(String value,String pattern) { return value!=null&&value.matches(pattern); }
    private static String clean(String value) { return value==null||value.isBlank()?null:value.strip(); }

    record Input(@NotBlank @Pattern(regexp=PROVIDERS) String provider,@NotBlank @Size(max=80) String destination,
        @NotBlank @Pattern(regexp=DOCUMENTS) String documentType,@NotBlank @Pattern(regexp=SOURCES) String sourceKind,
        @NotBlank @Size(max=80) String sourceCode,@NotBlank @Pattern(regexp=TARGETS) String targetType,
        @NotBlank @Size(max=100) String externalId,@Size(max=100) String accountId,
        @NotNull LocalDate effectiveFrom,LocalDate effectiveUntil,@NotNull Boolean active) { }
    record Mapping(UUID id,String provider,String destination,String documentType,String sourceKind,String sourceCode,
        String targetType,String externalId,String accountId,LocalDate effectiveFrom,LocalDate effectiveUntil,boolean active) { }
    record ExportInput(@NotBlank @Pattern(regexp=PROVIDERS) String provider,@NotBlank @Size(max=80) String destination,
        @NotBlank @Pattern(regexp=DOCUMENTS) String documentType,@NotNull UUID documentId) { }
    record Workspace(LocalDate businessDate,List<Mapping> mappings,List<Candidate> candidates) { }
    record SourceGroup(List<String> targetTypes,List<SourceChoice> choices) { }
    record SourceChoice(String code,String name,String nameAr,boolean active) {
        static SourceChoice fromMaster(MasterCatalog.Entry entry) {
            return new SourceChoice(entry.code(),entry.name(),entry.nameAr(),entry.active());
        }
        static SourceChoice codeOnly(String code) { return new SourceChoice(code,code,null,true); }
    }
    record Candidate(UUID id,String reference,String type,LocalDate date) { }
    record Issue(int row,String problem) { }
    record Check(boolean saved,int rows,List<Issue> issues) { }
    record Resolution(String sourceKind,String sourceCode,Mapping mapping) { }
    record ExportCheck(String reference,String status,LocalDate date,boolean ready,List<Resolution> checks) { }
    private record Document(String reference,String type,String status,LocalDate date,String tax,String party) { }
    private record InvoiceLineCodes(String charge,String configuredTax,String legacyTax) { }
    private record Row(int number,Input input) { }
    private record Key(String provider,String destination,String type,String kind,String code,LocalDate date) { }
}
