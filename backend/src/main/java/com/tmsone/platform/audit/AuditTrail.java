package com.tmsone.platform.audit;

import com.tmsone.platform.analytics.AnalyticsReports;
import com.tmsone.platform.analytics.AnalyticsWorkbook;
import com.tmsone.platform.analytics.AnalyticsWorkbook.Heading;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.settings.GridRules;
import com.tmsone.platform.settings.GridRules.Rule;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.ByteArrayOutputStream;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
class AuditTrail {
    private static final int PAGE_SIZE = 50;
    private static final int EXCEL_ROW_LIMIT = 1_048_575;
    private static final int PDF_LIMIT = 500;
    private static final Set<String> SOURCES = Set.of("ACTIVITY","CHANGE","IAM_CHANGE");
    private static final Filters UNFILTERED = new Filters(null,null,null,null,null,null,null,null,null,null,null,null);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Map<String,Label> MODULES = Map.ofEntries(
        title("IAM","IAM & Administration","إدارة الهوية والصلاحيات"),
        title("SETTINGS","Settings","الإعدادات"),
        title("MASTER_DATA","Master Data","البيانات الرئيسية"),
        title("TRANSPORT","Transport","النقل"),
        title("FLEET","Fleet","الأسطول"),
        title("FLEET_CARE","Fleet Care","العناية بالأسطول"),
        title("COMMERCIAL","Commercial","العمليات التجارية"),
        title("DIGITAL","Digital Ecosystem","المنظومة الرقمية"),
        title("INTEGRATIONS","Integrations","التكاملات"),
        title("ANALYTICS","Reports & Analytics","التقارير والتحليلات"),
        title("AI","AI & Forecasting","الذكاء الاصطناعي والتنبؤ"),
        title("OTHER","Other","أخرى")
    );
    private static final Map<String,Label> ACTIONS = Map.ofEntries(
        title("CREATED","Created","تم الإنشاء"),title("UPDATED","Updated","تم التحديث"),
        title("DELETED","Deleted","تم الحذف"),title("APPROVED","Approved","تمت الموافقة"),
        title("REJECTED","Rejected","تم الرفض"),title("DISPATCHED","Dispatched","تم الإرسال"),
        title("CANCELLED","Cancelled","تم الإلغاء"),title("DRAFTED","Drafted","تم إعداد المسودة"),
        title("COMPLETED","Completed","اكتمل"),title("PUBLISHED","Published","تم النشر"),
        title("CONFIRMED","Confirmed","تم التأكيد"),title("SETTLED","Settled","تمت التسوية"),
        title("CLOSED","Closed","تم الإغلاق"),title("ISSUED","Issued","تم الإصدار"),
        title("DELIVERED","Delivered","تم التسليم"),title("SUBMITTED","Submitted","تم التقديم"),
        title("REOPENED","Reopened","تمت إعادة الفتح"),title("RESOLVED","Resolved","تمت المعالجة"),
        title("ACCEPTED","Accepted","تم القبول"),title("RETURNED","Returned","تم الإرجاع"),
        title("VERIFIED","Verified","تم التحقق"),title("AWARDED","Awarded","تمت الترسية"),
        title("APPLIED","Applied","تم التطبيق"),title("BOOKED","Booked","تم الحجز"),
        title("RECORDED","Recorded","تم التسجيل"),title("SELECTED","Selected","تم الاختيار"),
        title("FAILED","Failed","فشل"),title("SIGNED","Signed off","تم الاعتماد"),
        title("SUSPENDED","Suspended","تم الإيقاف"),title("DEACTIVATED","Deactivated","تم إلغاء التنشيط"),
        title("ACTIVATED","Activated","تم التنشيط"),title("AVAILABLE","Available","متاح"),
        title("PENDING","Pending","قيد الانتظار"),title("QUEUED","Queued","في قائمة الانتظار"),
        title("POSTED","Posted","تم الترحيل"),title("REVIEW","Under review","قيد المراجعة"),
        title("PLANNED","Planned","تم التخطيط"),title("IN_TRANSIT","In transit","قيد النقل"),
        title("ROUTE_SELECTED","Route selected","تم اختيار المسار"),title("POD_RECORDED","Proof recorded","تم تسجيل إثبات التسليم"),
        title("DEPARTED","Departed","تمت المغادرة"),title("ARRIVED","Arrived","تم الوصول"),
        title("STOP_ARRIVED","Arrived at stop","تم الوصول إلى المحطة"),
        title("STOP_COMPLETED","Completed stop","اكتملت المحطة")
    );
    private static final List<Heading> HEADINGS = List.of(
        new Heading("Time","الوقت",29),new Heading("User","المستخدم",31),new Heading("Module","الوحدة",27),
        new Heading("Action","الإجراء",27),new Heading("Event","الحدث",49),new Heading("Record type","نوع السجل",32),
        new Heading("Record reference","مرجع السجل",38),new Heading("Record ID","معرّف السجل",38)
    );
    private static final DateTimeFormatter EXCEL_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss XXX",Locale.ROOT);

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final NamedParameterJdbcTemplate exportQuery;
    private final AuditRecordLinks links;
    private final RecordHistoryAccess historyAccess;

    AuditTrail(JdbcTemplate jdbc, AuditRecordLinks links, RecordHistoryAccess historyAccess) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
        var exportJdbc = new JdbcTemplate(jdbc.getDataSource());
        exportJdbc.setFetchSize(500);
        exportJdbc.setQueryTimeout(jdbc.getQueryTimeout());
        this.exportQuery = new NamedParameterJdbcTemplate(exportJdbc);
        this.links = links;
        this.historyAccess = historyAccess;
    }

    @Transactional(readOnly = true)
    public Page page(CurrentUser user, UUID tenant, UUID branch, Visibility visibility, Filters filters,
                     List<Rule> rules, String before) {
        ZoneId zone = scope(tenant,branch,visibility);
        Cursor cursor = decodeCursor(before,filters);
        OffsetDateTime snapshot = cursor == null ? snapshotTime() : OffsetDateTime.parse(cursor.snapshot());
        List<Row> rows = select(tenant,branch,zone,visibility,filters,rules,cursor,snapshot,PAGE_SIZE+1);
        List<Row> visible = rows.stream().limit(PAGE_SIZE).toList();
        var resolved = new HashMap<LinkKey,AuditRecordLinks.RelatedRecord>();
        List<Entry> entries = visible.stream().map(row -> {
            var key = new LinkKey(row.recordKind(),row.entityType(),row.reference(),row.event(),row.legacyKind());
            if (!resolved.containsKey(key)) {
                resolved.put(key,links.related(user,tenant,branch,visibility.grants(),key.kind(),key.entityType(),key.reference(),
                    key.event(),key.legacyKind()));
            }
            return row.entry(resolved.get(key));
        }).toList();
        String nextCursor = rows.size()>PAGE_SIZE ? encodeCursor(visible.getLast(),snapshot,filters) : null;
        return new Page(entries,nextCursor,zone.getId());
    }

    @Transactional(readOnly = true)
    public Detail detail(CurrentUser user, UUID tenant, UUID branch, Visibility visibility, String source, UUID id) {
        if (!SOURCES.contains(source)) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Audit event not found");
        ZoneId zone = scope(tenant,branch,visibility);
        var params = entryParameters(tenant,branch,zone,visibility,UNFILTERED)
            .addValue("eventId",id).addValue("eventSource",source);
        Row row = named.query(AuditTrailQuery.DETAIL,params,(rs,index) -> mapRow(rs,false)).stream().findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"Audit event not found"));
        Entry entry = row.entry(links.related(user,tenant,branch,visibility.grants(),row.recordKind(),row.entityType(),
            row.reference(),row.event(),row.legacyKind()));

        if ("ACTIVITY".equals(source)) {
            if ("number_series".equals(row.entityType()) && "settings.number_series.updated".equals(row.event())) {
                if (!visibility.grants().containsAll(Set.of("audit.history", "settings.view")))
                    return restricted(entry,zone);
                return detailOf(entry,zone,new Captured(numberSeriesChanges(tenant,id),null));
            }
            if ("commercial_cost_rule".equals(row.entityType()) && "commercial.allocation.changed".equals(row.event())) {
                if (!canReadBranchChanges(user,tenant,branch,visibility,"COST_POLICY",branch))
                    return restricted(entry,zone);
                // Allocation events already have an allowlisted before/after projection in Record History.
                return detailOf(entry,zone,new Captured(allocationChanges(tenant,branch,id),null));
            }
            String result = "authentication".equals(row.entityType()) ? explicitOutcome(tenant,id) : null;
            return new Detail(entry,zone.getId(),result,JSON.createArrayNode(),ChangeStatus.NOT_RECORDED,null);
        }
        if (!canReadChanges(user,tenant,branch,visibility,row,entry.relatedRecord())) return restricted(entry,zone);
        return detailOf(entry,zone,captured(tenant,branch,id,source));
    }

    private static Detail restricted(Entry entry, ZoneId zone) {
        return new Detail(entry,zone.getId(),null,JSON.createArrayNode(),ChangeStatus.RESTRICTED,null);
    }

    private static Detail detailOf(Entry entry, ZoneId zone, Captured captured) {
        ChangeStatus status = captured.changes().isEmpty() ? ChangeStatus.NOT_RECORDED : ChangeStatus.AVAILABLE;
        return new Detail(entry,zone.getId(),null,captured.changes(),status,captured.client());
    }

    private boolean canReadChanges(CurrentUser user, UUID tenant, UUID branch, Visibility visibility, Row row,
                                   AuditRecordLinks.RelatedRecord related) {
        if (row.recordUuid()==null) return false;
        if ("IAM_CHANGE".equals(row.source())) {
            // A tenant-wide IAM event reached this point only through the administrator scope.
            return visibility.grants().contains("audit.history") && related!=null && related.tenantScoped();
        }
        return canReadBranchChanges(user,tenant,branch,visibility,row.recordKind(),row.recordUuid());
    }

    private boolean canReadBranchChanges(CurrentUser user, UUID tenant, UUID branch, Visibility visibility,
                                         String kind, UUID record) {
        if (!visibility.grants().contains("audit.history")) return false;
        try {
            historyAccess.requireBranch(user,tenant,branch,kind,record);
            return true;
        } catch (ResponseStatusException denied) {
            if (Set.of(HttpStatus.UNAUTHORIZED,HttpStatus.FORBIDDEN,HttpStatus.NOT_FOUND).contains(denied.getStatusCode()))
                return false;
            throw denied;
        }
    }

    private Captured captured(UUID tenant, UUID branch, UUID id, String source) {
        String capture = "IAM_CHANGE".equals(source) ? "iam_record_history WHERE tenant_id=:tenant AND id=:id"
            : "record_history WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id";
        var p = new MapSqlParameterSource("tenant",tenant).addValue("branch",branch).addValue("id",id);
        var recorded = named.query("""
            SELECT browser,platform,changes::text AS differences FROM
            """ + capture,p,(rs,index) -> {
                String browser = rs.getString("browser");
                String platform = rs.getString("platform");
                return new Captured(JSON.readTree(rs.getString("differences")),
                    browser==null && platform==null ? null : new RecordHistory.Client(browser,platform));
            });
        return recorded.isEmpty() ? new Captured(JSON.createArrayNode(),null) : recorded.getFirst();
    }

    private JsonNode allocationChanges(UUID tenant, UUID branch, UUID id) {
        var p = new MapSqlParameterSource("tenant",tenant).addValue("branch",branch).addValue("id",branch)
            .addValue("branchText",branch.toString()).addValue("kind","COST_POLICY").addValue("eventId",id);
        return named.query(CostPolicyHistory.ACTIVITY_SQL + " AND a.id=:eventId",p,rs ->
            rs.next() ? JSON.readTree(rs.getString(7)) : JSON.createArrayNode());
    }

    private String explicitOutcome(UUID tenant, UUID id) {
        return jdbc.query("""
            SELECT outcome FROM audit_events WHERE tenant_id=? AND id=? AND entity_type='authentication'
              AND event_key LIKE 'iam.login.%' AND outcome IN ('SUCCESS','DENIED','FAILURE')
            """,rs -> rs.next() ? rs.getString(1) : null,tenant,id);
    }

    private JsonNode numberSeriesChanges(UUID tenant, UUID id) {
        return jdbc.query("""
            SELECT coalesce(jsonb_agg(jsonb_build_object(
                'field',field,'before',detail->'before'->field,'after',detail->'after'->field
            )), '[]'::jsonb)::text
            FROM audit_events CROSS JOIN (VALUES ('prefix'),('nextValue'),('padding')) AS fields(field)
            WHERE tenant_id=? AND id=? AND entity_type='number_series' AND event_key='settings.number_series.updated'
              AND (detail->'before'->field) IS DISTINCT FROM (detail->'after'->field)
            """,rs -> rs.next() ? JSON.readTree(rs.getString(1)) : JSON.createArrayNode(),tenant,id);
    }

    @Transactional(readOnly = true)
    public Options options(UUID tenant, UUID branch, Visibility visibility) {
        ZoneId zone = scope(tenant,branch,visibility);
        List<ActorOption> actors = new ArrayList<>();
        List<ActionOption> actions = new ArrayList<>();
        Set<String> modules = new TreeSet<>();
        named.query(AuditTrailQuery.OPTIONS,parameters(tenant,branch,zone,visibility,UNFILTERED),row -> {
            String id = row.getString("option_id");
            if ("actor".equals(row.getString("option_type"))) {
                actors.add(new ActorOption(id,row.getString("label")));
            } else {
                String module = row.getString("module");
                modules.add(module);
                actions.add(new ActionOption(id,module));
            }
        });
        return new Options(List.copyOf(actors),List.copyOf(modules),List.copyOf(actions),zone.getId());
    }

    @Transactional(readOnly = true)
    public byte[] export(UUID tenant, UUID branch, Visibility visibility, Filters filters, List<Rule> rules,
                         String visibleColumns, boolean arabic) {
        List<ExportColumn> columns = exportColumns(visibleColumns);
        List<Heading> headings = columns.isEmpty() ? HEADINGS : columns.stream().map(column -> column.heading).toList();
        ZoneId zone = scope(tenant,branch,visibility);
        var parameters = selectParameters(tenant,branch,zone,visibility,filters,null,snapshotTime(),EXCEL_ROW_LIMIT+1);
        String sql = AuditTrailQuery.entries(filters.sortKey(),filters.sortDirection(),rules,zone,parameters);
        var output = new ByteArrayOutputStream();
        AnalyticsWorkbook.writeTextRows(output,headings,arabic,write -> exportQuery.query(sql,parameters,rs -> {
            int count = 0;
            while (rs.next()) {
                if (++count > EXCEL_ROW_LIMIT) throw exportLimit(EXCEL_ROW_LIMIT);
                Row row = mapRow(rs,false);
                write.accept(columns.isEmpty() ? reportRow(row,zone,arabic)
                    : columns.stream().map(column -> column.value(row,zone,arabic)).toList());
            }
            return null;
        }));
        return output.toByteArray();
    }

    @Transactional(readOnly = true)
    public org.springframework.http.ResponseEntity<byte[]> exportPdf(UUID tenant, UUID branch, Visibility visibility,
            Filters filters, List<Rule> rules, boolean arabic) {
        ZoneId zone = scope(tenant,branch,visibility);
        List<Row> matches = select(tenant,branch,zone,visibility,filters,rules,null,snapshotTime(),PDF_LIMIT+1);
        if (matches.size()>PDF_LIMIT) throw exportLimit(PDF_LIMIT);
        var rows = matches.stream().map(row -> reportRow(row,zone,arabic)).toList();
        return com.tmsone.platform.documents.TmsOnePdf.document(arabic,true,"User activity report","تقرير نشاط المستخدمين",null)
            .table(HEADINGS.stream().map(h -> arabic ? h.titleAr() : h.title()).toList(),rows)
            .download("tmsOne.ai-audit-trail.pdf");
    }

    private static ResponseStatusException exportLimit(int limit) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,
            "The export exceeds " + limit + " events. Apply filters to narrow the export.");
    }

    private static List<String> reportRow(Row row, ZoneId zone, boolean arabic) {
        return List.of(
            EXCEL_TIME.format(row.occurredAt().atZoneSameInstant(zone)),
            row.actor()==null ? row.actorId()==null ? arabic ? "النظام" : "System" : row.actorId().toString() : row.actor(),
            caption(MODULES,row.module(),arabic),caption(ACTIONS,row.action(),arabic),
            row.event(),text(row.entityType()),row.displayReference()==null?text(row.reference()):row.displayReference(),
            text(row.reference())
        );
    }

    private static List<ExportColumn> exportColumns(String encoded) {
        if (encoded==null) return List.of();
        Set<ExportColumn> columns = new LinkedHashSet<>();
        for (String key : encoded.split(",",-1)) {
            try {
                if (!columns.add(ExportColumn.valueOf(key))) throw new IllegalArgumentException();
            } catch (IllegalArgumentException invalid) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose valid visible audit columns");
            }
        }
        return List.copyOf(columns);
    }

    private ZoneId scope(UUID tenant, UUID branch, Visibility visibility) {
        if (visibility.iamManager())
            jdbc.queryForObject("SELECT set_config('tmsone.iam_history_tenant', ?, true)",String.class,tenant.toString());
        String timezone = jdbc.queryForObject("SELECT timezone FROM branches WHERE tenant_id=? AND id=?",
            String.class,tenant,branch);
        return ZoneId.of(timezone);
    }

    private List<Row> select(UUID tenant, UUID branch, ZoneId zone, Visibility visibility, Filters filters,
                             List<Rule> rules, Cursor cursor, OffsetDateTime snapshot, int limit) {
        var parameters = selectParameters(tenant,branch,zone,visibility,filters,cursor,snapshot,limit);
        String sql = AuditTrailQuery.entries(filters.sortKey(),filters.sortDirection(),rules,zone,parameters);
        return named.query(sql,parameters,(rs,index) -> mapRow(rs,true));
    }

    private static MapSqlParameterSource selectParameters(UUID tenant, UUID branch, ZoneId zone, Visibility visibility,
             Filters filters, Cursor cursor, OffsetDateTime snapshot, int limit) {
        boolean arabic = "ar".equals(filters.locale());
        return entryParameters(tenant,branch,zone,visibility,filters)
            .addValue("q",search(filters.q())).addValue("limit",limit)
            .addValue("eventQuery",search(filters.event())).addValue("recordQuery",search(filters.record()))
            .addValue("userQuery",search(filters.user())).addValue("snapshot",snapshot)
            .addValue("moduleLabels",labels(MODULES,arabic)).addValue("actionLabels",labels(ACTIONS,arabic))
            .addValue("systemLabel",arabic ? "النظام" : "System").addValue("unknownLabel",arabic ? "مستخدم غير معروف" : "Unknown user")
            .addValue("module",filters.module()).addValue("action",filters.action())
            .addValue("beforeAt",cursor==null?null:OffsetDateTime.parse(cursor.time()))
            .addValue("beforeId",cursor==null?null:UUID.fromString(cursor.id()))
            .addValue("beforeSource",cursor==null?null:cursor.source()).addValue("beforeValue",cursor==null?null:cursor.value());
    }

    private static Row mapRow(ResultSet rs, boolean sorted) throws SQLException {
        return new Row(rs.getObject("id",UUID.class),rs.getObject("occurred_at",OffsetDateTime.class),
            rs.getString("event"),rs.getString("module"),rs.getString("action"),rs.getString("entity_type"),
            rs.getString("reference"),rs.getObject("actor_user_id",UUID.class),rs.getString("actor"),
            rs.getString("source"),rs.getString("record_kind"),rs.getString("legacy_kind"),
            rs.getObject("record_uuid",UUID.class),rs.getString("display_reference"),sorted ? rs.getString("sort_value") : null);
    }

    private static MapSqlParameterSource entryParameters(UUID tenant, UUID branch, ZoneId zone,
                                                         Visibility visibility, Filters filters) {
        List<String> permissions = visibility.grants().stream()
            .filter(Set.of("fleet.view","finance.view","transport.view")::contains).toList();
        return parameters(tenant,branch,zone,visibility,filters)
            .addValue("referencePermissions",permissions.isEmpty()?List.of(""):permissions);
    }

    private static MapSqlParameterSource parameters(UUID tenant, UUID branch, ZoneId zone, Visibility visibility, Filters filters) {
        LocalDate from = filters.from();
        LocalDate to = filters.to();
        if (from!=null && to!=null && from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"The start date must be on or before the end date");
        }
        if (filters.module()!=null && !MODULES.containsKey(filters.module())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a valid audit module");
        }
        if (filters.action()!=null && !filters.action().matches("[A-Z][A-Z0-9_]{0,119}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a valid audit action");
        }
        boolean system = "system".equals(filters.actorId());
        UUID actor = filters.actorId()==null || system ? null : uuid(filters.actorId(),"Choose a valid audit user");
        var grants = visibility.grants();
        var reportSources = grants.contains("analytics.view") ? AnalyticsReports.permittedSourceIds(grants) : List.<String>of();
        return new MapSqlParameterSource().addValue("tenant",tenant).addValue("branch",branch)
            .addValue("tenantText",tenant.toString()).addValue("branchText",branch.toString())
            .addValue("fromAt",startOfDay(from==null?null:checkedDate(from),zone))
            .addValue("untilAt",startOfDay(to==null?null:checkedDate(to).plusDays(1),zone))
            .addValue("iamManager",visibility.iamManager()).addValue("viewer",visibility.viewer())
            .addValue("analytics",grants.contains("analytics.view"))
            .addValue("reportSources",reportSources.isEmpty()?List.of(""):reportSources)
            .addValue("settings",grants.contains("settings.view"))
            .addValue("transport",grants.contains("transport.view"))
            .addValue("scheduling",grants.contains("transport.create"))
            .addValue("fleet",grants.contains("fleet.view"))
            .addValue("fleetCare",grants.contains("fleet_care.view"))
            .addValue("finance",grants.contains("finance.view"))
            .addValue("integrations",grants.contains("integrations.view"))
            .addValue("digital",grants.contains("digital.view"))
            .addValue("digitalConfigure",grants.contains("digital.configure"))
            .addValue("controlTower",grants.contains("control_tower.view"))
            .addValue("system",system).addValue("actor",actor);
    }

    private static LocalDate checkedDate(LocalDate date) {
        if (date.getYear()<1 || date.getYear()>9999) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a date with a four-digit year");
        }
        return date;
    }

    private static OffsetDateTime startOfDay(LocalDate date, ZoneId zone) {
        return date==null ? null : date.atStartOfDay(zone).toOffsetDateTime();
    }

    private OffsetDateTime snapshotTime() {
        return jdbc.queryForObject("SELECT transaction_timestamp()",(rs,index) -> rs.getObject(1,OffsetDateTime.class));
    }

    private static String encodeCursor(Row row, OffsetDateTime snapshot, Filters filters) {
        var cursor = new Cursor(row.occurredAt().toString(),row.id().toString(),row.source(),row.sortValue(),
            snapshot.toString(),filters.sortKey().name(),filters.sortDirection().name(),filters.locale());
        return Base64.getUrlEncoder().withoutPadding().encodeToString(JSON.writeValueAsBytes(cursor));
    }

    private static Cursor decodeCursor(String token, Filters filters) {
        if (token==null) return null;
        try {
            var cursor = JSON.readValue(Base64.getUrlDecoder().decode(token),Cursor.class);
            var time = OffsetDateTime.parse(cursor.time());
            var snapshot = OffsetDateTime.parse(cursor.snapshot());
            if (time.isAfter(snapshot) || !SOURCES.contains(cursor.source()) || cursor.value()==null
                    || !filters.sortKey().name().equals(cursor.sort()) || !filters.sortDirection().name().equals(cursor.direction())
                    || !java.util.Objects.equals(filters.locale(),cursor.locale())) throw new IllegalArgumentException();
            UUID.fromString(cursor.id());
            return cursor;
        } catch (RuntimeException error) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Reload the first page of the audit trail");
        }
    }

    private static UUID uuid(String value, String error) {
        try {
            UUID parsed = UUID.fromString(value);
            if (!parsed.toString().equalsIgnoreCase(value)) throw new IllegalArgumentException();
            return parsed;
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,error);
        }
    }

    private static Map.Entry<String,Label> title(String code, String en, String ar) {
        return Map.entry(code,new Label(en,ar));
    }

    private static String caption(Map<String,Label> set, String code, boolean arabic) {
        Label label = set.get(code);
        return label==null ? code.replace('_',' ') : arabic ? label.ar() : label.en();
    }

    private static String labels(Map<String,Label> set, boolean arabic) {
        var localized = new HashMap<String,String>();
        set.forEach((code,label) -> localized.put(code,arabic ? label.ar() : label.en()));
        return JSON.writeValueAsString(localized);
    }

    private static String search(String value) {
        return GridRules.fold(text(value));
    }

    private static String text(String value) { return value==null ? "" : value; }

    private enum ExportColumn {
        EVENT(new Heading("Event","الحدث",49)), USER(new Heading("User","المستخدم",31)),
        TIME(new Heading("Time","الوقت",29)), RECORD(new Heading("Related record","السجل المرتبط",38));

        private final Heading heading;

        ExportColumn(Heading heading) { this.heading = heading; }

        private String value(Row row, ZoneId zone, boolean arabic) {
            return switch (this) {
                case EVENT -> row.event() + " · " + caption(MODULES,row.module(),arabic);
                case USER -> row.actor()!=null && !row.actor().isBlank() ? row.actor() : row.actorId()==null
                    ? arabic ? "النظام" : "System"
                    : arabic ? "مستخدم غير معروف" : "Unknown user";
                case TIME -> EXCEL_TIME.format(row.occurredAt().atZoneSameInstant(zone));
                case RECORD -> row.displayReference()==null ? text(row.reference()) : row.displayReference();
            };
        }
    }

    record Filters(@Size(max=120) String q,@Size(max=36) String actorId,
                   @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
                   @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,
                   @Size(max=32) String module,@Size(max=120) String action,
                   @Size(max=120) String event,@Size(max=120) String record,@Size(max=120) String user,
                   AuditTrailQuery.Sort sort,AuditTrailQuery.Direction direction,
                   @Pattern(regexp="en|ar") String locale) {
        AuditTrailQuery.Sort sortKey() { return sort == null ? AuditTrailQuery.Sort.TIME : sort; }
        AuditTrailQuery.Direction sortDirection() { return direction == null ? AuditTrailQuery.Direction.DESC : direction; }
    }

    record Page(List<Entry> entries,String nextCursor,String timeZone) { }
    record Entry(UUID id,OffsetDateTime occurredAt,String event,String module,String action,String entityType,
                 String reference,UUID actorId,String actor,String source,String displayReference,
                 AuditRecordLinks.RelatedRecord relatedRecord) { }
    record Options(List<ActorOption> actors,List<String> modules,List<ActionOption> actions,String timeZone) { }
    record Detail(Entry entry,String timeZone,String outcome,JsonNode changes,ChangeStatus changeStatus,RecordHistory.Client client) { }
    enum ChangeStatus { AVAILABLE, NOT_RECORDED, RESTRICTED }
    record ActorOption(String id,String name) { }
    record ActionOption(String id,String module) { }
    record Visibility(UUID viewer,boolean iamManager,Set<String> grants) { }
    private record Label(String en,String ar) { }
    private record Cursor(String time,String id,String source,String value,String snapshot,String sort,String direction,String locale) { }
    private record LinkKey(String kind,String entityType,String reference,String event,String legacyKind) { }
    private record Captured(JsonNode changes,RecordHistory.Client client) { }
    private record Row(UUID id,OffsetDateTime occurredAt,String event,String module,String action,String entityType,
                       String reference,UUID actorId,String actor,String source,String recordKind,String legacyKind,
                       UUID recordUuid,String displayReference,String sortValue) {
        Entry entry(AuditRecordLinks.RelatedRecord related) {
            return new Entry(id,occurredAt,event,module,action,entityType,reference,actorId,actor,source,
                displayReference,related);
        }
    }
}
