package com.tmsone.platform.documents;

import static com.tmsone.platform.documents.TmsOnePdf.PRINT_BRANCH;
import static com.tmsone.platform.documents.TmsOnePdf.PRINT_ORGANIZATION;

import com.tmsone.platform.iam.CurrentUser;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Service
public class DocumentDesignerService {
    private static final int MASTER_VERSION = 1;
    private static final String TEMPLATES = """
        SELECT t.id,t.document_type,t.name,t.customer_id,c.name AS customer_name,
               t.version,t.published_version,t.updated_at,t.variant,t.draft_layout::text AS layout
        FROM digital_print_templates t
        LEFT JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(t.tenant_id,t.branch_id,t.customer_id)
        WHERE t.tenant_id=:tenant AND t.branch_id=:branch
        """;
    private static final String PUBLISHED_SCOPE = """
        FROM digital_print_templates
        WHERE (tenant_id,branch_id,document_type)=(:tenant,:branch,:type)
          AND published_layout IS NOT NULL AND (customer_id IS NULL OR customer_id=:customer)
        """;
    private static final String PUBLISHED_ORDER = """
        ORDER BY (customer_id IS NOT NULL) DESC,updated_at DESC,id
        """;

    private final NamedParameterJdbcTemplate db;
    private final ObjectMapper json;
    private final TenantPrintDefaults defaults;
    private final Map<DocumentType,DocumentSource> sources;
    private final Map<UUID,Template> masters;

    DocumentDesignerService(NamedParameterJdbcTemplate db, ObjectMapper json, TenantPrintDefaults defaults,
            List<DocumentSource> providers) {
        this.db = db;
        this.json = json;
        this.defaults = defaults;
        var available = new EnumMap<DocumentType,DocumentSource>(DocumentType.class);
        for (var provider : providers) {
            for (var type : provider.types()) {
                if (available.putIfAbsent(type, provider) != null) {
                    throw new IllegalStateException("Duplicate document source for " + type);
                }
            }
        }
        this.sources = Map.copyOf(available);
        this.masters = available.keySet().stream().map(DocumentDesignerService::master)
            .collect(Collectors.toUnmodifiableMap(Template::id, template -> template));
    }

    List<TypeInfo> types() {
        return sources.keySet().stream().sorted().map(type -> new TypeInfo(type, type.en(), type.ar(),
                type.customerScoped(), source(type).fields(type), source(type).bodySections(type))).toList();
    }

    List<Template> templates(UUID tenant, UUID branch) {
        return Stream.concat(
            masters.values().stream().sorted(Comparator.comparing(Template::type)),
            templates(TEMPLATES + " ORDER BY t.updated_at DESC,t.id", scope(tenant,branch)).stream()
        ).toList();
    }

    TenantPrintDefaults.Settings printDefaults(UUID tenant) {
        return defaults.settings(tenant);
    }

    @Transactional
    public Map<DocumentType,UUID> setPrintDefault(CurrentUser actor, UUID tenant, UUID branch, DocumentType type, UUID templateId) {
        source(type);
        lockPublication(tenant,branch);
        if (templateId == null) {
            defaults.clear(tenant,type);
        } else {
            Template master = masters.get(templateId);
            if (master != null && master.type() == type) {
                defaults.set(tenant,type,templateId,null,null);
            } else {
                var published = chooseLocalPrint(tenant,branch,type,null,templateId);
                if (published == null) throw invalid("Select a shared master or a published branch-wide template of this document type");
                defaults.set(tenant,type,templateId,published.option().name(),published.layout());
            }
        }
        db.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (:tenant,:actor,'document_print_default.updated','document_print_default',:type,
                jsonb_build_object('branchId',cast(:branch as text),'templateId',cast(:template as text)))
            """, scope(tenant,branch).addValue("actor",actor.id()).addValue("type",type.name())
                .addValue("template",templateId,Types.OTHER));
        return defaults.settings(tenant).selections();
    }

    List<DocumentSource.RecordChoice> records(CurrentUser actor, UUID tenant, UUID branch, DocumentType type, String query) {
        return source(type).records(actor, tenant, branch, type, filter(query));
    }

    List<DocumentSource.RecordChoice> customers(UUID tenant, UUID branch, String query) {
        return db.query("""
            SELECT id,code,name FROM transport_customers
            WHERE tenant_id=:tenant AND branch_id=:branch
              AND (strpos(lower(code),lower(:search))>0 OR strpos(lower(name),lower(:search))>0)
            ORDER BY name,code,id LIMIT 60
            """, scope(tenant,branch).addValue("search",filter(query)),
            (rs,n) -> new DocumentSource.RecordChoice(rs.getObject("id",UUID.class),rs.getString("code"),rs.getString("name")));
    }

    @Transactional
    public Template create(CurrentUser actor, UUID tenant, UUID branch, DocumentType type, String name, UUID customer,
            DocumentLayout layout) {
        return insert(actor,tenant,branch,type,name,customer,layout,false);
    }

    @Transactional
    public Template copy(CurrentUser actor, UUID tenant, UUID branch, UUID id, String name, int version, DocumentLayout layout) {
        Template current = template(tenant,branch,id);
        checkVersion(current,version);
        return insert(actor,tenant,branch,current.type(),name,current.customerId(),layout,true);
    }

    private Template insert(CurrentUser actor, UUID tenant, UUID branch, DocumentType type, String name, UUID customer,
            DocumentLayout layout, boolean variant) {
        DocumentLayout validated = validate(type,layout);
        if (customer != null) {
            if (!type.customerScoped()) throw invalid("This document type uses a branch-wide template");
            Boolean exists = db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM transport_customers WHERE (tenant_id,branch_id,id)=(:tenant,:branch,:customer))
                """, scope(tenant,branch).addValue("customer",customer), Boolean.class);
            if (!Boolean.TRUE.equals(exists)) throw invalid("Select a customer from this branch");
        }
        UUID id = db.queryForObject("""
            INSERT INTO digital_print_templates(tenant_id,branch_id,document_type,customer_id,name,draft_layout,updated_by,variant)
            VALUES (:tenant,:branch,:type,:customer,:name,cast(:layout as jsonb),:actor,:variant) RETURNING id
            """, scope(tenant,branch).addValue("type",type.name()).addValue("customer",customer,Types.OTHER)
                .addValue("name",templateName(name)).addValue("layout",json.writeValueAsString(validated))
                .addValue("actor",actor.id()).addValue("variant",variant), UUID.class);
        audit(actor,tenant,branch,id,variant ? "document_template.copied" : "document_template.created",1);
        return template(tenant,branch,id);
    }

    @Transactional
    public Template update(CurrentUser actor, UUID tenant, UUID branch, UUID id, String name, int version, DocumentLayout layout) {
        rejectMasterEdit(id);
        Template current = template(tenant,branch,id);
        checkVersion(current,version);
        if (!current.variant() && current.publishedVersion() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "The published standard is protected. Save the changes as a new template.");
        }
        DocumentLayout validated = validate(current.type(),layout);
        int updated = db.update("""
            UPDATE digital_print_templates SET name=:name,draft_layout=cast(:layout as jsonb),
                version=version+1,updated_at=now(),updated_by=:actor
            WHERE (tenant_id,branch_id,id,version)=(:tenant,:branch,:id,:version)
            """, scope(tenant,branch).addValue("id",id).addValue("version",version)
                .addValue("name",templateName(name)).addValue("layout",json.writeValueAsString(validated))
                .addValue("actor",actor.id()));
        if (updated == 0) throw conflict();
        audit(actor,tenant,branch,id,"document_template.updated",version+1);
        return template(tenant,branch,id);
    }

    @Transactional
    public Template publication(CurrentUser actor, UUID tenant, UUID branch, UUID id, int version, boolean publish) {
        rejectMasterEdit(id);
        // Serialize publication inside the branch so switchovers retain exactly one published snapshot per scope.
        lockPublication(tenant,branch);
        Template current = template(tenant,branch,id);
        checkVersion(current,version);
        if (publish && Integer.valueOf(version).equals(current.publishedVersion())
                || !publish && current.publishedVersion() == null) return current;
        var params = scope(tenant,branch).addValue("id",id).addValue("version",version).addValue("publish",publish)
            .addValue("actor",actor.id()).addValue("type",current.type().name()).addValue("customer",current.customerId(),Types.OTHER);
        if (publish && !current.variant()) {
            List<ReplacedTemplate> replaced = db.query("""
                UPDATE digital_print_templates SET published_version=NULL,published_layout=NULL,version=version+1,
                    updated_at=now(),updated_by=:actor
                WHERE (tenant_id,branch_id,document_type)=(:tenant,:branch,:type)
                  AND customer_id IS NOT DISTINCT FROM cast(:customer as uuid) AND id<>:id
                  AND published_layout IS NOT NULL AND NOT variant
                RETURNING id,version
                """, params,(rs,n) -> new ReplacedTemplate(rs.getObject("id",UUID.class),rs.getInt("version")));
            for (var prior : replaced) {
                defaults.clearForTemplate(tenant,prior.id());
                audit(actor,tenant,branch,prior.id(),"document_template.replaced",prior.version());
            }
        }
        int updated = db.update("""
            UPDATE digital_print_templates SET
                published_version=CASE WHEN :publish THEN version+1 ELSE NULL END,
                published_layout=CASE WHEN :publish THEN draft_layout ELSE NULL END,
                version=version+1,updated_at=now(),updated_by=:actor
            WHERE (tenant_id,branch_id,id,version)=(:tenant,:branch,:id,:version)
            """, params);
        if (updated == 0) throw conflict();
        // A tenant-wide copy represents the version selected by an administrator.
        // Publishing a revised source must not share that layout with other branches automatically.
        defaults.clearForTemplate(tenant,id);
        audit(actor,tenant,branch,id,publish ? "document_template.published" : "document_template.unpublished",version+1);
        return template(tenant,branch,id);
    }

    ResponseEntity<byte[]> preview(CurrentUser actor, UUID tenant, UUID branch, DocumentType type, UUID recordId,
            boolean arabic, DocumentLayout layout) {
        DocumentLayout validated = validate(type,layout);
        var record = source(type).read(actor,tenant,branch,type,recordId,arabic);
        return applyLayout(tenant,branch,validated,record.document(),record.values()).preview("tmsOne.ai-print-preview.pdf");
    }

    TmsOnePdf.PreviewData previewData(CurrentUser actor, UUID tenant, UUID branch, DocumentType type,
            UUID recordId, boolean arabic) {
        var provider = source(type);
        if (recordId == null) {
            var records = provider.records(actor,tenant,branch,type,"");
            if (records.isEmpty()) {
                return new TmsOnePdf.PreviewData(arabic ? type.ar() : type.en(),null,
                    printValues(tenant,branch,arabic,Map.of()),List.of(),List.of());
            }
            recordId = records.getFirst().id();
        }
        var record = provider.read(actor,tenant,branch,type,recordId,arabic);
        return record.document().previewData(provider.fields(type),printValues(tenant,branch,arabic,record.values()));
    }

    @Transactional(readOnly=true)
    ResponseEntity<byte[]> downloadPublished(CurrentUser actor, UUID tenant, UUID branch, UUID id, UUID recordId, boolean arabic) {
        Template template = template(tenant,branch,id);
        DocumentLayout layout = template.master() ? template.layout() : publishedLayout(tenant,branch,id);
        if (layout == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Published print template not found");
        var record = source(template.type()).read(actor,tenant,branch,template.type(),recordId,arabic);
        if (template.customerId() != null && !template.customerId().equals(record.customerId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"No transaction matches the template's customer scope");
        }
        String filename = record.filename().replaceFirst("\\.pdf$", "") + "-" + template.name() + (arabic ? "-ar.pdf" : "-en.pdf");
        return applyLayout(tenant,branch,layout,record.document(),record.values()).download(filename);
    }

    public ResponseEntity<byte[]> download(UUID tenant, UUID branch, DocumentType type, UUID customer,
            TmsOnePdf.Document document, Map<String,Object> values, String filename) {
        return format(tenant,branch,type,customer,document,values).download(filename);
    }

    public TmsOnePdf.Document format(UUID tenant, UUID branch, DocumentType type, UUID customer, TmsOnePdf.Document document,
            Map<String,Object> values) {
        PrintLayout tenantDefault = tenantPrintLayout(tenant,type);
        PrintLayout selected = tenantDefault == null ? chooseLocalPrint(tenant,branch,type,customer,null) : tenantDefault;
        return selected == null ? document : applyLayout(tenant,branch,selected.layout(),document,values);
    }

    @Transactional(readOnly=true)
    public TransactionTemplates transactionTemplates(CurrentUser user, UUID tenant, UUID branch, DocumentType type, UUID recordId) {
        var record = source(type).read(user,tenant,branch,type,recordId,false);
        var choices = new ArrayList<PrintOption>();
        var master = masters.values().stream().filter(item -> item.type() == type).findFirst().orElseThrow();
        choices.add(masterPrintOption(master));
        PrintLayout tenantDefault = tenantPrintLayout(tenant,type);
        if (tenantDefault != null && !tenantDefault.option().master()) choices.add(tenantDefault.option());
        List<PublishedOption> local = db.query("SELECT id,name,variant " + PUBLISHED_SCOPE + PUBLISHED_ORDER,
            printScope(tenant,branch,type,record.customerId()), (rs,n) -> new PublishedOption(
                new PrintOption(rs.getObject("id",UUID.class),rs.getString("name"),null,false,false),rs.getBoolean("variant")));
        for (var item : local) {
            if (tenantDefault == null || !item.option().id().equals(tenantDefault.sourceId())) choices.add(item.option());
        }
        UUID defaultId = tenantDefault == null
            ? local.stream().filter(item -> !item.variant()).map(item -> item.option().id()).findFirst().orElse(null)
            : tenantDefault.option().id();
        return new TransactionTemplates(List.copyOf(choices),defaultId);
    }

    @Transactional(readOnly=true)
    public ResponseEntity<byte[]> transactionPdf(CurrentUser user, UUID tenant, UUID branch, DocumentType type,
            UUID recordId, UUID templateId, boolean arabic, boolean inline) {
        var record = source(type).read(user,tenant,branch,type,recordId,arabic);
        TmsOnePdf.Document document;
        if (templateId == null) {
            document = format(tenant,branch,type,record.customerId(),record.document(),record.values());
        } else {
            PrintLayout selected = explicitPrintLayout(tenant,branch,type,record.customerId(),templateId);
            document = applyLayout(tenant,branch,selected.layout(),record.document(),record.values());
        }
        return inline ? document.preview(record.filename()) : document.download(record.filename());
    }

    private PrintLayout explicitPrintLayout(UUID tenant, UUID branch, DocumentType type, UUID customer, UUID templateId) {
        Template master = masters.get(templateId);
        if (master != null && master.type() == type) return new PrintLayout(masterPrintOption(master),master.layout(),master.id());
        PrintLayout tenantDefault = tenantPrintLayout(tenant,type);
        if (tenantDefault != null && tenantDefault.option().id().equals(templateId)) return tenantDefault;
        PrintLayout local = chooseLocalPrint(tenant,branch,type,customer,templateId);
        if (local == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Print template is unavailable for this transaction");
        return local;
    }

    private PrintLayout tenantPrintLayout(UUID tenant, DocumentType type) {
        var setting = defaults.find(tenant,type);
        if (setting == null) return null;
        if (setting.snapshot() != null) {
            return new PrintLayout(new PrintOption(setting.selectionId(),setting.snapshotName(),null,false,true),
                setting.snapshot(),setting.sourceId());
        }
        Template master = masters.get(setting.sourceId());
        return master != null && master.type() == type ? new PrintLayout(masterPrintOption(master),master.layout(),master.id()) : null;
    }

    private PrintLayout chooseLocalPrint(UUID tenant, UUID branch, DocumentType type, UUID customer, UUID templateId) {
        String restriction = templateId == null ? " AND NOT variant " : " AND id=:id ";
        return db.query("SELECT id,name,published_layout::text AS layout " + PUBLISHED_SCOPE + restriction + PUBLISHED_ORDER + " LIMIT 1",
            printScope(tenant,branch,type,customer).addValue("id",templateId), rs -> !rs.next() ? null :
                new PrintLayout(new PrintOption(rs.getObject("id",UUID.class),rs.getString("name"),null,false,false),
                    json.readValue(rs.getString("layout"),DocumentLayout.class),rs.getObject("id",UUID.class)));
    }

    private static PrintOption masterPrintOption(Template master) {
        return new PrintOption(master.id(),master.name(),master.nameAr(),true,false);
    }

    private DocumentLayout publishedLayout(UUID tenant, UUID branch, UUID id) {
        return db.query("""
            SELECT published_layout::text FROM digital_print_templates
            WHERE (tenant_id,branch_id,id)=(:tenant,:branch,:id) AND published_layout IS NOT NULL
            """, scope(tenant,branch).addValue("id",id),
            rs -> rs.next() ? json.readValue(rs.getString(1),DocumentLayout.class) : null);
    }

    private TmsOnePdf.Document applyLayout(UUID tenant, UUID branch, DocumentLayout layout,
            TmsOnePdf.Document document, Map<String,Object> values) {
        boolean usesIdentity = layout.blocks().stream().anyMatch(block -> identityField(block.field())
            || block.visibleWhen() != null && identityField(block.visibleWhen().field()));
        return document.withLayout(layout,usesIdentity ? printValues(tenant,branch,document.arabic(),values) : values);
    }

    private static boolean identityField(String key) {
        return PRINT_ORGANIZATION.equals(key) || PRINT_BRANCH.equals(key);
    }

    private Map<String,Object> printValues(UUID tenant, UUID branch, boolean arabic, Map<String,Object> values) {
        var data = new LinkedHashMap<>(values);
        db.query("""
            SELECT CASE WHEN :arabic THEN coalesce(nullif(btrim(t.name_ar),''),t.name) ELSE t.name END,
                   CASE WHEN :arabic THEN coalesce(nullif(btrim(b.name_ar),''),b.name) ELSE b.name END
            FROM tenants t JOIN branches b ON b.tenant_id=t.id
            WHERE t.id=:tenant AND b.id=:branch
            """, scope(tenant,branch).addValue("arabic",arabic), rs -> {
                data.put(PRINT_ORGANIZATION,rs.getString(1));
                data.put(PRINT_BRANCH,rs.getString(2));
            });
        return data;
    }

    private List<Template> templates(String sql, MapSqlParameterSource params) {
        return db.query(sql,params,(rs,n) -> new Template(rs.getObject("id",UUID.class),DocumentType.valueOf(rs.getString("document_type")),
            rs.getString("name"),rs.getObject("customer_id",UUID.class),rs.getString("customer_name"),rs.getInt("version"),
            rs.getObject("published_version",Integer.class),rs.getObject("updated_at",OffsetDateTime.class),rs.getBoolean("variant"),
            json.readValue(rs.getString("layout"),DocumentLayout.class),false,null));
    }

    private Template template(UUID tenant, UUID branch, UUID id) {
        Template master = masters.get(id);
        if (master != null) return master;
        return templates(TEMPLATES + " AND t.id=:id",scope(tenant,branch).addValue("id",id)).stream().findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"Document template not found"));
    }

    private void rejectMasterEdit(UUID id) {
        if (masters.containsKey(id)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Shared master templates are protected. Save changes as a new template.");
        }
    }

    private static Template master(DocumentType type) {
        String orientation = switch (type) {
            case TRIP_SHEET, INVOICE, CREDIT_NOTE -> "LANDSCAPE";
            default -> "PORTRAIT";
        };
        var layout = new DocumentLayout("A4",orientation,14,13,17,13,9,2,null,List.of(
            new DocumentLayout.Block("FIELD",1,"START","BOLD",null,null,null,PRINT_ORGANIZATION,"DEFAULT",null),
            new DocumentLayout.Block("FIELD",1,"END","BOLD",null,null,null,PRINT_BRANCH,"DEFAULT",null),
            new DocumentLayout.Block("CONTENT",2,"START","NORMAL",null,null,null,null,"DEFAULT",null)),null);
        return new Template(type.masterTemplateId(),type,"Master | " + type.en(),null,null,MASTER_VERSION,MASTER_VERSION,null,false,layout,
            true,"قالب أساسي | " + type.ar());
    }

    private DocumentLayout validate(DocumentType type, DocumentLayout layout) {
        if (layout == null) throw invalid("A document layout is required");
        var provider = source(type);
        var keys = provider.fields(type).stream().map(DocumentSource.Field::key).collect(Collectors.toSet());
        return DocumentLayout.validate(layout,keys,provider.bodySections(type));
    }

    private DocumentSource source(DocumentType type) {
        if (type == null || !sources.containsKey(type)) throw invalid("Select an available document type");
        return sources.get(type);
    }

    private void audit(CurrentUser actor, UUID tenant, UUID branch, UUID id, String event, int version) {
        db.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (:tenant,:actor,:event,'document_template',cast(:id as text),
                jsonb_build_object('branchId',cast(:branch as text),'version',cast(:version as integer)))
            """, scope(tenant,branch).addValue("id",id).addValue("actor",actor.id()).addValue("event",event).addValue("version",version));
    }

    private void lockPublication(UUID tenant, UUID branch) {
        db.queryForObject("""
            SELECT 1 FROM pg_advisory_xact_lock(hashtextextended('tmsone:document-print:' || cast(:branch as text),0))
            """, scope(tenant,branch), Integer.class);
    }

    private static MapSqlParameterSource printScope(UUID tenant, UUID branch, DocumentType type, UUID customer) {
        return scope(tenant,branch).addValue("type",type.name()).addValue("customer",customer,Types.OTHER);
    }

    private static MapSqlParameterSource scope(UUID tenant, UUID branch) {
        return new MapSqlParameterSource().addValue("tenant",tenant).addValue("branch",branch);
    }

    private static String filter(String query) {
        if (query == null) return "";
        if (query.length() > 120) throw invalid("Search must be at most 120 characters");
        return query.strip();
    }

    private static String templateName(String name) {
        if (name == null || name.isBlank() || name.strip().length() > 120) throw invalid("Enter a template name of up to 120 characters");
        return name.strip();
    }

    private static void checkVersion(Template template, int version) {
        if (version != template.version()) throw conflict();
    }

    private static ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT,"This template has changed. Reload it before saving or publishing.");
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);
    }

    record TypeInfo(DocumentType type,String en,String ar,boolean customerScoped,List<DocumentSource.Field> fields,
                    List<TmsOnePdf.BodySection> bodySections) { }
    record Template(UUID id,DocumentType type,String name,UUID customerId,String customerName,int version,Integer publishedVersion,
                    OffsetDateTime updatedAt,boolean variant,DocumentLayout layout,boolean master,String nameAr) { }
    record PrintOption(UUID id,String name,String nameAr,boolean master,boolean tenantDefault) { }
    record TransactionTemplates(List<PrintOption> templates,UUID defaultTemplateId) { }
    private record PrintLayout(PrintOption option,DocumentLayout layout,UUID sourceId) { }
    private record PublishedOption(PrintOption option,boolean variant) { }
    private record ReplacedTemplate(UUID id,int version) { }
}
