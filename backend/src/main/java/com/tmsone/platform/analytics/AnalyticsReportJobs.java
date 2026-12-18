package com.tmsone.platform.analytics;

import static com.tmsone.platform.analytics.AnalyticsReports.*;

import com.tmsone.platform.analytics.AnalyticsReportCatalog.Column;
import com.tmsone.platform.analytics.AnalyticsReportCatalog.Report;
import com.tmsone.platform.database.DatabaseScope;
import com.tmsone.platform.settings.GridRules;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Service
class AnalyticsReportJobs {
    private static final int EXCEL_DATA_ROWS = 1_048_575;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String OWNED = " WHERE tenant_id=:tenant AND branch_id=:branch AND owner_id=:owner ";
    private static final String STATUS_FIELDS = """
        id,source,status,delivery_status,schedule_id,scheduled_for,row_count,truncated,error_text,created_at,finished_at
        """;
    private static final String RUN_FIELDS = STATUS_FIELDS + ",definition::text AS definition,snapshot::text AS snapshot";
    private static final String VIEW_FIELDS = "id,name,definition::text AS definition,updated_at";
    private static final String SCHEDULE_FIELDS = """
        id,name,definition::text AS definition,cadence,weekday,run_time,lookback_days,timezone,recipient,
        active,next_run_at,last_run_at
        """;

    private final AnalyticsReports reports;
    private final NamedParameterJdbcTemplate db;
    private final NamedParameterJdbcTemplate streamingDb;

    AnalyticsReportJobs(AnalyticsReports reports, NamedParameterJdbcTemplate db) {
        this.reports = reports;
        this.db = db;
        var streamingJdbc = new JdbcTemplate(db.getJdbcTemplate().getDataSource());
        streamingJdbc.setFetchSize(1000);
        this.streamingDb = new NamedParameterJdbcTemplate(streamingJdbc);
    }

    List<SavedView> views(Scope scope, List<Report> allowed) {
        return db.query("SELECT " + VIEW_FIELDS + " FROM analytics_saved_views" + OWNED
                + " AND definition->>'source' IN (:sources) ORDER BY updated_at DESC LIMIT 150",
            allowed(scope,allowed),AnalyticsReportJobs::savedView);
    }

    SavedView saveView(Scope scope, UUID id, ViewInput input) {
        Spec spec = reports.validate(scope,input.definition());
        if (id!=null) {
            SavedView prior = view(scope,id);
            reports.authorized(scope,prior.definition().source(),false);
        }
        var bindings = params(scope).addValue("id",id).addValue("name",input.name().strip())
            .addValue("definition",JSON.writeValueAsString(spec));
        try {
            UUID saved = db.queryForObject(id==null?"""
                INSERT INTO analytics_saved_views(tenant_id,branch_id,owner_id,name,definition)
                VALUES(:tenant,:branch,:owner,:name,cast(:definition AS jsonb)) RETURNING id
                """:"""
                UPDATE analytics_saved_views SET name=:name,definition=cast(:definition AS jsonb),updated_at=now()
                """ + OWNED + " AND id=:id RETURNING id",bindings,UUID.class);
            return view(scope,saved);
        } catch (DuplicateKeyException error) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"A saved view already uses that name");
        }
    }

    void removeView(Scope scope, UUID id) {
        var existing = view(scope,id);
        reports.authorized(scope,existing.definition().source(),false);
        db.update("DELETE FROM analytics_saved_views" + OWNED + " AND id=:id",params(scope).addValue("id",id));
    }

    private SavedView view(Scope scope, UUID id) {
        return db.query("SELECT " + VIEW_FIELDS + " FROM analytics_saved_views" + OWNED + " AND id=:id",
            params(scope).addValue("id",id),AnalyticsReportJobs::savedView).stream().findFirst().orElseThrow(AnalyticsReports::missing);
    }

    List<Schedule> schedules(Scope scope, List<Report> allowed) {
        return db.query("SELECT " + SCHEDULE_FIELDS + " FROM analytics_report_schedules" + OWNED
                + " AND definition->>'source' IN (:sources) ORDER BY next_run_at,id LIMIT 150",
            allowed(scope,allowed),AnalyticsReportJobs::schedule);
    }

    Schedule saveSchedule(Scope scope, UUID id, ScheduleInput input) {
        Spec spec = reports.validate(scope,input.definition());
        if (id!=null) {
            Schedule prior = schedule(scope,id);
            reports.authorized(scope,prior.definition().source(),false);
        }
        ZoneId zone;
        LocalTime runTime;
        try {
            zone = ZoneId.of(input.timezone());
            runTime = LocalTime.parse(input.runTime());
        } catch (DateTimeException error) {
            throw invalid("Enter a valid time and time zone");
        }
        String recipient = input.recipient()==null || input.recipient().isBlank()?null:input.recipient().strip();
        if (recipient!=null) reports.authorized(scope,spec.source(),true);
        OffsetDateTime next = next(OffsetDateTime.now(), zone, input.cadence(), input.weekday(), runTime);
        var bindings = params(scope).addValue("id",id).addValue("name",input.name().strip())
            .addValue("definition",JSON.writeValueAsString(spec)).addValue("cadence",input.cadence()).addValue("weekday",input.weekday())
            .addValue("time",runTime).addValue("lookback",input.lookbackDays()).addValue("zone",zone.getId())
            .addValue("recipient",recipient).addValue("active",input.active()).addValue("next",next);
        UUID saved = db.queryForObject(id==null?"""
            INSERT INTO analytics_report_schedules(tenant_id,branch_id,owner_id,name,definition,cadence,weekday,run_time,
                lookback_days,timezone,recipient,active,next_run_at)
            VALUES(:tenant,:branch,:owner,:name,cast(:definition AS jsonb),:cadence,:weekday,:time,:lookback,:zone,:recipient,:active,:next)
            RETURNING id
            """:"""
            UPDATE analytics_report_schedules SET name=:name,definition=cast(:definition AS jsonb),cadence=:cadence,
                weekday=:weekday,run_time=:time,lookback_days=:lookback,timezone=:zone,recipient=:recipient,
                active=:active,next_run_at=:next,updated_at=now()
            """ + OWNED + " AND id=:id RETURNING id",bindings,UUID.class);
        return schedule(scope,saved);
    }

    private Schedule schedule(Scope scope, UUID id) {
        return db.query("SELECT " + SCHEDULE_FIELDS + " FROM analytics_report_schedules" + OWNED + " AND id=:id",
            params(scope).addValue("id",id),AnalyticsReportJobs::schedule).stream().findFirst().orElseThrow(AnalyticsReports::missing);
    }

    List<RunSummary> runs(Scope scope, List<Report> allowed) {
        return db.query("SELECT " + STATUS_FIELDS + " FROM analytics_report_runs" + OWNED
                + " AND source IN (:sources) ORDER BY created_at DESC,id DESC LIMIT 100",
            allowed(scope,allowed),AnalyticsReportJobs::summary);
    }

    @Transactional(readOnly=true)
    public GridPage<?> register(Scope scope,String register,int offset,int limit,GridQuery grid,boolean arabic) {
        var query = registerQuery(scope,register,grid,arabic);
        return switch (register) {
            case "views" -> queryPage(query.plan(),VIEW_FIELDS,offset,limit,AnalyticsReportJobs::savedView);
            case "schedules" -> queryPage(query.plan(),SCHEDULE_FIELDS,offset,limit,AnalyticsReportJobs::schedule);
            case "runs" -> queryPage(query.plan(),STATUS_FIELDS,offset,limit,AnalyticsReportJobs::summary);
            default -> throw missing();
        };
    }

    private RegisterQuery registerQuery(Scope scope,String register,GridQuery grid,boolean arabic) {
        var catalog = reports.catalog(scope);
        var titles = new LinkedHashMap<String,String>();
        for (var report : catalog) titles.put(report.id(),arabic ? report.titleAr() : report.title());
        var bindings = params(scope).addValue("sources",catalog.isEmpty() ? List.of("") : catalog.stream().map(Report::id).toList())
            .addValue("titles",JSON.writeValueAsString(titles)).addValue("q",grid.q()).addValue("timezone",scope.zone().getId());
        String sourceTitle = "CAST(:titles AS jsonb)->>(definition->>'source')";
        return switch (register) {
            case "views" -> queryRegister("analytics_saved_views","definition->>'source'",Map.of(
                "name",textField("name","name","View","العرض"),
                "source",textField(sourceTitle,sourceTitle,"Report source","مصدر التقرير"),
                "updated",timeField("updated_at","Updated","تحديث")),
                "updated_at DESC,id",grid,bindings);
            case "schedules" -> {
                bindings.addValue("activeText",arabic ? "نشط" : "Active")
                    .addValue("pausedText",arabic ? "متوقف" : "Paused")
                    .addValue("daily",arabic ? "يومي" : "Daily");
                var weekdays = arabic ? List.of("الاثنين","الثلاثاء","الأربعاء","الخميس","الجمعة","السبت","الأحد")
                    : List.of("Monday","Tuesday","Wednesday","Thursday","Friday","Saturday","Sunday");
                bindings.addValue("weekdays",JSON.writeValueAsString(weekdays));
                String cadence = """
                    concat_ws(' ',CASE WHEN cadence='DAILY' THEN :daily
                        ELSE CAST(:weekdays AS jsonb)->>(weekday-1) END,left(run_time::text,5),timezone)
                    """;
                String status = "CASE WHEN active THEN :activeText ELSE :pausedText END";
                yield queryRegister("analytics_report_schedules","definition->>'source'",Map.of(
                    "name",textField("name","concat_ws(' ',name," + sourceTitle + ")","Schedule","الجدول"),
                    "cadence",textField(cadence,cadence,"Cadence","التكرار"),
                    "next",timeField("CASE WHEN active THEN next_run_at END","Next run","التشغيل التالي"),
                    "recipient",textField("recipient","recipient","Recipient","المستلم"),
                    "status",new GridField(status,status,"CHOICE","Status","الحالة")),
                    "next_run_at,id",grid,bindings);
            }
            case "runs" -> {
                bindings.addValue("queued",arabic ? "في قائمة الانتظار" : "Queued")
                    .addValue("complete",arabic ? "مكتمل" : "Complete").addValue("failed",arabic ? "تعذر التشغيل" : "Failed")
                    .addValue("scheduled",arabic ? "مجدول" : "Scheduled")
                    .addValue("pending",arabic ? "بانتظار موصل البريد" : "Pending email connector")
                    .addValue("local",arabic ? "داخل التطبيق" : "In app");
                String status = "CASE status WHEN 'QUEUED' THEN :queued WHEN 'COMPLETE' THEN :complete ELSE :failed END";
                String title = "CAST(:titles AS jsonb)->>source";
                String delivery = "CASE WHEN delivery_status='PENDING_CONNECTOR' THEN :pending ELSE :local END";
                yield queryRegister("analytics_report_runs","source",Map.of(
                    "source",textField(title,"concat_ws(' '," + title + ",CASE WHEN schedule_id IS NOT NULL THEN :scheduled END)",
                        "Report","التقرير"),
                    "created",timeField("created_at","Created","تم الإنشاء"),
                    "status",new GridField(status,"concat_ws(' '," + status + ",error_text)","CHOICE","Run status","حالة التشغيل"),
                    "rows",new GridField("row_count","row_count","NUMBER","Rows","الصفوف"),
                    "delivery",new GridField(delivery,delivery,"CHOICE","Delivery","التسليم")),
                    "created_at DESC,id DESC",grid,bindings);
            }
            default -> throw missing();
        };
    }

    private RegisterQuery queryRegister(String table,String source,Map<String,GridField> fields,
            String defaultOrder,GridQuery grid,MapSqlParameterSource bindings) {
        if ((!grid.filterBy().isEmpty() && !fields.containsKey(grid.filterBy()))
                || (!grid.sortBy().isEmpty() && !fields.containsKey(grid.sortBy()))) throw invalid("Choose a column in this register");
        String match = grid.filterBy().isEmpty() ? "concat_ws(' '," + String.join(",",
            fields.values().stream().map(GridField::search).toList()) + ")" : fields.get(grid.filterBy()).search();
        String where = " FROM " + table + OWNED + " AND " + source + " IN (:sources)";
        if (!grid.q().isEmpty()) where += " AND strpos(lower(coalesce(CAST(" + match + " AS text),'')),lower(:q))>0";
        where += advancedPredicates(grid.rules(),fields::get,bindings);
        String order = grid.sortBy().isEmpty() ? defaultOrder
            : fields.get(grid.sortBy()).order() + grid.orderSuffix() + ",id";
        return new RegisterQuery(new GridPlan(where,order,bindings),fields);
    }

    private int count(GridPlan plan) {
        return db.queryForObject("SELECT count(*)" + plan.from(),plan.bindings(),Integer.class);
    }

    private <T> GridPage<T> queryPage(GridPlan plan,String projection,int offset,int limit,RowMapper<T> reader) {
        int count = count(plan);
        if (offset>=count) return new GridPage<>(List.of(),count);
        var rows = db.query(plan.select(projection) + " LIMIT :limit OFFSET :offset",
            plan.bindings().addValue("offset",offset).addValue("limit",limit),reader);
        return new GridPage<>(rows,count);
    }

    private static GridField textField(String order,String search,String title,String titleAr) {
        return new GridField(order,search,"TEXT",title,titleAr);
    }

    private static GridField timeField(String expression,String title,String titleAr) {
        return new GridField(expression,expression,"TIME",title,titleAr);
    }

    private record GridField(String order,String search,String kind,String title,String titleAr) {
        String export() {
            return "TIME".equals(kind) ? "to_char(timezone(:timezone," + order + "),'YYYY-MM-DD HH24:MI')"
                : "CAST(" + search + " AS text)";
        }
    }

    private record GridPlan(String from,String order,MapSqlParameterSource bindings) {
        String select(String projection) { return "SELECT " + projection + from + " ORDER BY " + order; }
    }

    private record RegisterQuery(GridPlan plan,Map<String,GridField> fields) { }

    RunDetail run(Scope scope, UUID id) {
        return run(scope,id,0,1000);
    }

    RunDetail run(Scope scope, UUID id, int offset, int limit) {
        return run(scope,id,offset,limit,GridQuery.DEFAULT);
    }

    RunDetail run(Scope scope, UUID id, int offset, int limit, GridQuery grid) {
        var result = runMetadata(scope,id);
        if (result.data()==null) return result;
        var snapshot = result.data();
        if (grid.active()) {
            var page = queryRun(scope,result,offset,limit,grid);
            return new RunDetail(result.summary(),result.definition(),new Snapshot(snapshot.columns(),page.rows(),
                snapshot.truncated()),page.totalRows());
        }
        var rows = page(scope,result,offset,limit);
        return new RunDetail(result.summary(),result.definition(),new Snapshot(snapshot.columns(),rows,snapshot.truncated()));
    }

    private GridPage<List<String>> queryRun(Scope scope, RunDetail run, int offset, int limit, GridQuery grid) {
        return queryPage(runQuery(scope,run,grid),"cells",offset,limit,AnalyticsReportJobs::readCells);
    }

    private GridPlan runQuery(Scope scope, RunDetail run, GridQuery grid) {
        var columns = run.data().columns();
        var bindings = params(scope).addValue("run",run.summary().id()).addValue("q",grid.q())
            .addValue("timezone",scope.zone().getId());
        String source = """
            SELECT ordinal,cells FROM analytics_report_run_rows
            WHERE tenant_id=:tenant AND branch_id=:branch AND run_id=:run
            """;
        if (!run.data().rows().isEmpty()) {
            // Earlier runs recorded complete rows in their JSON snapshot.
            source = """
                SELECT ordinal,ARRAY(SELECT jsonb_array_elements_text(row_data)) AS cells
                FROM jsonb_array_elements(CAST(:legacy AS jsonb)) WITH ORDINALITY AS legacy_rows(row_data,ordinal)
                """;
            bindings.addValue("legacy",JSON.writeValueAsString(run.data().rows()));
        }
        String match = "array_to_string(cells,' ')";
        if (!grid.filterBy().isEmpty()) {
            bindings.addValue("filterIndex",columnIndex(columns,grid.filterBy()) + 1);
            match = "(cells)[CAST(:filterIndex AS integer)]";
        }
        String where = " FROM (" + source + ") report_rows WHERE true";
        if (!grid.q().isEmpty()) where += " AND strpos(lower(coalesce(" + match + ",'')),lower(:q))>0";
        where += advancedPredicates(grid.rules(),key -> {
            int index = columnIndex(columns,key);
            var column = columns.get(index);
            String cell = "(cells)[" + (index+1) + "]";
            return new GridField(typedCell(cell,column.kind()),cell,column.kind(),column.title(),column.titleAr());
        },bindings);
        String order = "ordinal";
        if (!grid.sortBy().isEmpty()) {
            int index = columnIndex(columns,grid.sortBy());
            bindings.addValue("sortIndex",index + 1);
            String cell = "(cells)[CAST(:sortIndex AS integer)]";
            String sortValue = "TEXT".equals(columns.get(index).kind()) ? "lower(" + cell + ")"
                : typedCell(cell,columns.get(index).kind());
            order = sortValue + grid.orderSuffix() + ",ordinal";
        }
        return new GridPlan(where,order,bindings);
    }

    private static String typedCell(String cell,String kind) {
        String type = switch (kind) {
            case "NUMBER", "MONEY" -> "numeric";
            case "DATE" -> "date";
            case "TIME" -> "timestamptz";
            default -> null;
        };
        return type==null ? cell
            : "CASE WHEN pg_input_is_valid(" + cell + ",'" + type + "') THEN CAST(" + cell + " AS " + type + ") END";
    }

    private static String advancedPredicates(List<GridRules.Rule> rules,Function<String,GridField> fieldByKey,
                                             MapSqlParameterSource bindings) {
        var where = new StringBuilder();
        for (int index=0;index<rules.size();index++) {
            var rule = rules.get(index);
            var field = fieldByKey.apply(rule.column());
            if (field==null) throw invalid("Choose a column included in this grid");
            where.append(" AND (").append(advancedPredicate(field,rule,"gridRule"+index,bindings)).append(")");
        }
        return where.toString();
    }

    private static String advancedPredicate(GridField field,GridRules.Rule rule,String parameter,MapSqlParameterSource bindings) {
        boolean numeric = "NUMBER".equals(field.kind()) || "MONEY".equals(field.kind());
        boolean date = "DATE".equals(field.kind()) || "TIME".equals(field.kind());
        boolean choice = "CHOICE".equals(field.kind());
        if (rule.operator()==GridRules.Operator.EMPTY || rule.operator()==GridRules.Operator.NOT_EMPTY) {
            return "coalesce(btrim(CAST(" + field.order() + " AS text)),'')"
                + (rule.operator()==GridRules.Operator.EMPTY ? "=''" : "<>''");
        }
        String argument = ":" + parameter;
        if (rule.operator()==GridRules.Operator.ONE_OF) {
            if (!choice) throw invalid("Choose a supported filter for this column");
            bindings.addValue(parameter,rule.values().stream().map(GridRules::fold).toList());
            return foldedText(field.order()) + " IN (" + argument + ")";
        }
        if (rule.operator()==GridRules.Operator.CONTAINS || rule.operator()==GridRules.Operator.STARTS_WITH) {
            if (numeric || date || choice && rule.operator()==GridRules.Operator.STARTS_WITH) {
                throw invalid("Choose a supported filter for this column");
            }
            bindings.addValue(parameter,GridRules.fold(rule.value()));
            return "strpos(" + foldedText(choice ? field.order() : field.search()) + "," + argument + ")"
                + (rule.operator()==GridRules.Operator.CONTAINS ? ">0" : "=1");
        }
        if (rule.operator()!=GridRules.Operator.EQUALS && !numeric && !date) {
            throw invalid("Choose a supported filter for this column");
        }
        String expression = field.order();
        String value = GridRules.fold(rule.value());
        try {
            if (numeric) {
                value = value.replace("٬","").replace('٫','.');
                if (!value.matches("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)")) {
                    throw invalid("Enter a valid number for this column");
                }
                bindings.addValue(parameter,new BigDecimal(value));
            } else if (date) {
                LocalDate day = LocalDate.parse(value);
                if (day.getYear()<1 || day.getYear()>9999) throw invalid("Enter a valid date for this column");
                bindings.addValue(parameter,day);
                if ("TIME".equals(field.kind())) expression = "CAST(timezone(:timezone," + expression + ") AS date)";
            } else {
                bindings.addValue(parameter,value);
                expression = foldedText(expression);
            }
        } catch (DateTimeException invalidDate) {
            throw invalid("Enter a valid date for this column");
        }
        return expression + switch (rule.operator()) {
            case EQUALS -> " = ";
            case GTE -> " >= ";
            case LTE -> " <= ";
            default -> throw invalid("Choose a supported filter for this column");
        } + argument;
    }

    private static String foldedText(String expression) {
        return "translate(lower(coalesce(CAST(" + expression + " AS text),'')),"
            + "'٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹','01234567890123456789')";
    }

    GridExport runGridExport(Scope scope,RunDetail run,GridQuery grid,List<String> keys) {
        var columns = run.data().columns();
        validateExportColumns(keys,columns.size());
        var indices = keys.stream().map(key -> columnIndex(columns,key)).toList();
        return new GridExport(runQuery(scope,run,grid),indices.stream().map(columns::get).toList(),"cells",
            (rs,n) -> {
                var row = readCells(rs,n);
                return indices.stream().map(row::get).toList();
            });
    }

    GridExport registerGridExport(Scope scope,String register,GridQuery grid,boolean arabic,List<String> keys) {
        var query = registerQuery(scope,register,grid,arabic);
        validateExportColumns(keys,query.fields().size());
        var fields = keys.stream().map(query.fields()::get).toList();
        if (fields.contains(null)) throw invalid("Choose visible columns included in this grid");
        var columns = fields.stream().map(field -> new Column("",field.title(),field.titleAr(),field.kind())).toList();
        // Keep export aliases distinct from the source columns used by the ORDER BY.
        var projections = new ArrayList<String>(fields.size());
        for (int i=0;i<fields.size();i++) projections.add(fields.get(i).export() + " AS grid_export_" + i);
        return new GridExport(query.plan(),columns,String.join(",",projections),
            (rs,n) -> {
                var row = new ArrayList<String>(columns.size());
                for (int i=1;i<=columns.size();i++) row.add(rs.getString(i));
                return row;
            });
    }

    private static void validateExportColumns(List<String> keys,int maxColumns) {
        if (keys==null || keys.isEmpty() || keys.size()>maxColumns || keys.stream().anyMatch(java.util.Objects::isNull)
                || new HashSet<>(keys).size()!=keys.size()) {
            throw invalid("Choose distinct visible columns included in this grid");
        }
    }

    void validateExportSize(GridExport export) {
        if (count(export.plan())>EXCEL_DATA_ROWS) throw invalid("Excel supports up to 1,048,575 data rows on one sheet");
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public void writeGrid(OutputStream output,GridExport export,boolean arabic) {
        validateExportSize(export);
        AnalyticsWorkbook.write(output,export.columns(),arabic,consumer -> streamingDb.query(
            export.plan().select(export.projection()),export.plan().bindings(),
            (RowCallbackHandler) rs -> consumer.accept(export.reader().mapRow(rs,0))));
    }

    record GridExport(GridPlan plan,List<Column> columns,String projection,RowMapper<List<String>> reader) { }

    private static int columnIndex(List<AnalyticsReportCatalog.Column> columns,String key) {
        for (int i=0;i<columns.size();i++) if (columns.get(i).key().equals(key)) return i;
        throw invalid("Choose a column included in this report");
    }

    RunDetail runMetadata(Scope scope, UUID id) {
        var result = db.query("SELECT " + RUN_FIELDS + " FROM analytics_report_runs" + OWNED + " AND id=:id",
            params(scope).addValue("id",id),(rs,n) -> {
                String snapshot = rs.getString("snapshot");
                return new RunDetail(summary(rs,n),readSpec(rs),snapshot==null?null:JSON.readValue(snapshot,Snapshot.class));
            }).stream().findFirst().orElseThrow(AnalyticsReports::missing);
        reports.authorized(scope,result.summary().source(),false);
        return result;
    }

    List<List<String>> page(Scope scope, RunDetail run, int offset, int limit) {
        if (run.data()==null || offset>=run.summary().rowCount()) return List.of();
        if (!run.data().rows().isEmpty()) {
            var rows = run.data().rows();
            return rows.subList(offset,Math.min(rows.size(),offset+limit));
        }
        return db.query("""
            SELECT cells FROM analytics_report_run_rows
            WHERE tenant_id=:tenant AND branch_id=:branch AND run_id=:run
              AND ordinal>:offset AND ordinal<=:last
            ORDER BY ordinal
            """, params(scope).addValue("run",run.summary().id()).addValue("offset",offset).addValue("last",(long) offset+limit),
            AnalyticsReportJobs::readCells);
    }

    private static List<String> readCells(ResultSet rs,int n) throws SQLException {
        var cells = rs.getArray("cells");
        try {
            return java.util.Arrays.asList((String[]) cells.getArray());
        } finally {
            cells.free();
        }
    }

    UUID queue(Scope scope, Spec requested) {
        Spec spec = reports.validate(scope,requested);
        return db.queryForObject("""
            INSERT INTO analytics_report_runs(tenant_id,branch_id,owner_id,source,definition)
            VALUES(:tenant,:branch,:owner,:source,cast(:definition AS jsonb)) RETURNING id
            """,params(scope).addValue("source",spec.source()).addValue("definition",JSON.writeValueAsString(spec)),UUID.class);
    }

    List<DatabaseScope.Branch> activeQueueBranches() {
        return db.query("""
            SELECT b.tenant_id,b.id FROM branches b JOIN tenants t ON t.id=b.tenant_id
            WHERE b.active AND t.status='ACTIVE' ORDER BY b.tenant_id,b.id
            """, new MapSqlParameterSource(), (rs, n) -> new DatabaseScope.Branch(
                rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)));
    }

    List<UUID> dueSchedules(DatabaseScope.Branch branch) {
        return db.queryForList("""
            SELECT id FROM analytics_report_schedules
            WHERE tenant_id=:tenant AND branch_id=:branch AND active AND next_run_at<=now()
            ORDER BY next_run_at,id LIMIT 20
            """,queueScope(branch),UUID.class);
    }

    @Transactional
    public void enqueueDue(UUID id) {
        db.query("""
            SELECT tenant_id,branch_id,owner_id,
            """ + SCHEDULE_FIELDS + """
            FROM analytics_report_schedules WHERE id=:id AND active AND next_run_at<=now() FOR UPDATE SKIP LOCKED
            """,new MapSqlParameterSource("id",id),(rs,n) -> {
                return new OwnedSchedule(rs.getObject("tenant_id",UUID.class),rs.getObject("branch_id",UUID.class),
                    rs.getObject("owner_id",UUID.class),schedule(rs,n));
            }).stream().findFirst().ifPresent(this::queueScheduled);
    }

    private void queueScheduled(OwnedSchedule owner) {
        var row = owner.schedule();
        var zone = ZoneId.of(row.timezone());
        var scheduled = row.nextRunAt();
        LocalDate day = scheduled.atZoneSameInstant(zone).toLocalDate();
        Spec def = row.definition();
        Spec request = new Spec(def.source(),def.columns(),day.minusDays(row.lookbackDays()-1L).toString(),
            day.toString(),def.customerId(),def.vehicleId(),def.groupBy(),def.scenarioRevenuePct(),def.scenarioCostPct());
        var args = new MapSqlParameterSource("id",row.id()).addValue("tenant",owner.tenant()).addValue("branch",owner.branch())
            .addValue("owner",owner.owner()).addValue("time",scheduled).addValue("source",def.source())
            .addValue("definition",JSON.writeValueAsString(request)).addValue("recipient",row.recipient());
        db.update("""
            INSERT INTO analytics_report_runs(tenant_id,branch_id,owner_id,source,definition,schedule_id,scheduled_for,recipient)
            VALUES(:tenant,:branch,:owner,:source,cast(:definition AS jsonb),:id,:time,:recipient)
            ON CONFLICT(schedule_id,scheduled_for) DO NOTHING
            """,args);
        OffsetDateTime next = next(OffsetDateTime.now(),zone,row.cadence(),row.weekday(),LocalTime.parse(row.runTime()));
        db.update("""
            UPDATE analytics_report_schedules SET next_run_at=:next,last_run_at=:time WHERE id=:id
            """,args.addValue("next",next));
    }

    List<UUID> queuedRuns(DatabaseScope.Branch branch) {
        return db.queryForList("""
            SELECT id FROM analytics_report_runs
            WHERE tenant_id=:tenant AND branch_id=:branch AND status='QUEUED'
            ORDER BY created_at,id LIMIT 20
            """,queueScope(branch),UUID.class);
    }

    private static MapSqlParameterSource queueScope(DatabaseScope.Branch branch) {
        return new MapSqlParameterSource("tenant",branch.tenant()).addValue("branch",branch.branch());
    }

    @Transactional
    public void execute(UUID id, boolean skipLocked) {
        String lock = skipLocked?" FOR UPDATE SKIP LOCKED":" FOR UPDATE";
        db.query("""
            SELECT tenant_id,branch_id,owner_id,recipient,definition::text AS definition
            FROM analytics_report_runs WHERE id=:id AND status='QUEUED'
            """ + lock,new MapSqlParameterSource("id",id),(rs,n) ->
            new OwnedRun(rs.getObject("tenant_id",UUID.class),rs.getObject("branch_id",UUID.class),rs.getObject("owner_id",UUID.class),
                rs.getString("recipient"),readSpec(rs))).stream().findFirst().ifPresent(run -> {
                    Scope scope = reports.ownerScope(run.owner(),run.tenant(),run.branch());
                    if (run.recipient()!=null) reports.authorized(scope,run.definition().source(),true);
                    StoredSnapshot snapshot = reports.calculate(scope,run.definition(),id);
                    db.update("""
                        UPDATE analytics_report_runs SET status='COMPLETE',snapshot=cast(:snapshot AS jsonb),
                            row_count=:rows,truncated=:truncated,delivery_status=:delivery,finished_at=now() WHERE id=:id
                        """,new MapSqlParameterSource("id",id).addValue("snapshot",JSON.writeValueAsString(snapshot.metadata()))
                            .addValue("rows",snapshot.rowCount()).addValue("truncated",false)
                            .addValue("delivery",run.recipient()==null?"LOCAL":"PENDING_CONNECTOR"));
                });
    }

    void failed(UUID id, String message) {
        db.update("""
            UPDATE analytics_report_runs SET status='FAILED',error_text=:error,finished_at=now()
            WHERE id=:id AND status='QUEUED'
            """,new MapSqlParameterSource("id",id).addValue("error",message));
    }

    private static OffsetDateTime next(OffsetDateTime after, ZoneId zone, String cadence, int weekday, LocalTime time) {
        LocalDate date = after.atZoneSameInstant(zone).toLocalDate();
        for (int offset=0; offset<=7; offset++) {
            LocalDate candidate = date.plusDays(offset);
            if (cadence.equals("WEEKLY") && candidate.getDayOfWeek().getValue()!=weekday) continue;
            var run = candidate.atTime(time).atZone(zone).toOffsetDateTime();
            if (run.isAfter(after)) return run;
        }
        throw invalid("Could not determine the next report time");
    }

    private static MapSqlParameterSource allowed(Scope scope, List<Report> allowed) {
        return params(scope).addValue("sources",allowed.stream().map(Report::id).toList());
    }

    private static SavedView savedView(ResultSet rs, int n) throws SQLException {
        return new SavedView(rs.getObject("id",UUID.class),rs.getString("name"),readSpec(rs),
            rs.getObject("updated_at",OffsetDateTime.class));
    }

    private static Schedule schedule(ResultSet rs, int n) throws SQLException {
        return new Schedule(rs.getObject("id",UUID.class),rs.getString("name"),readSpec(rs),rs.getString("cadence"),
            rs.getInt("weekday"),rs.getObject("run_time",LocalTime.class).toString(),rs.getInt("lookback_days"),rs.getString("timezone"),
            rs.getString("recipient"),rs.getBoolean("active"),rs.getObject("next_run_at",OffsetDateTime.class),
            rs.getObject("last_run_at",OffsetDateTime.class));
    }

    private static RunSummary summary(ResultSet rs, int n) throws SQLException {
        return new RunSummary(rs.getObject("id",UUID.class),rs.getString("source"),rs.getString("status"),rs.getString("delivery_status"),
            rs.getObject("schedule_id",UUID.class),rs.getObject("scheduled_for",OffsetDateTime.class),rs.getObject("row_count",Integer.class),
            rs.getBoolean("truncated"),rs.getString("error_text"),rs.getObject("created_at",OffsetDateTime.class),
            rs.getObject("finished_at",OffsetDateTime.class));
    }

    private static Spec readSpec(ResultSet rs) throws SQLException {
        return JSON.readValue(rs.getString("definition"),Spec.class);
    }

    record ViewInput(@NotBlank @Size(max=120) String name,@NotNull @Valid Spec definition) { }
    record ScheduleInput(@NotBlank @Size(max=120) String name,@NotNull @Valid Spec definition,
                         @NotBlank @Pattern(regexp="DAILY|WEEKLY") String cadence,@NotNull @Min(1) @Max(7) Integer weekday,
                         @NotBlank @Size(max=10) String runTime,@NotNull @Min(1) @Max(366) Integer lookbackDays,
                         @NotBlank @Size(max=80) String timezone,@Email @Size(max=254) String recipient,@NotNull Boolean active) { }
    record SavedView(UUID id,String name,Spec definition,OffsetDateTime updatedAt) { }
    record Schedule(UUID id,String name,Spec definition,String cadence,int weekday,String runTime,int lookbackDays,String timezone,
                    String recipient,boolean active,OffsetDateTime nextRunAt,OffsetDateTime lastRunAt) { }
    record RunSummary(UUID id,String source,String status,String deliveryStatus,UUID scheduleId,OffsetDateTime scheduledFor,
                      Integer rowCount,boolean truncated,String errorText,OffsetDateTime createdAt,OffsetDateTime finishedAt) { }
    record RunDetail(RunSummary summary,Spec definition,Snapshot data,Integer matchingRows) {
        RunDetail(RunSummary summary,Spec definition,Snapshot data) {
            this(summary,definition,data,null);
        }
    }
    record GridPage<T>(List<T> rows,int totalRows) { }
    record GridQuery(String q,String filterBy,String sortBy,String direction,List<GridRules.Rule> rules) {
        static final GridQuery DEFAULT = new GridQuery("","","","asc");

        GridQuery(String q,String filterBy,String sortBy,String direction) {
            this(q,filterBy,sortBy,direction,List.of());
        }

        GridQuery {
            q = q==null ? "" : q;
            filterBy = filterBy==null ? "" : filterBy;
            sortBy = sortBy==null ? "" : sortBy;
            direction = direction==null ? "asc" : direction;
            q = q.strip();
            if (q.length()>160 || filterBy.length()>40 || sortBy.length()>40
                    || !("asc".equals(direction) || "desc".equals(direction))) throw invalid("Choose valid report grid controls");
            q = q.replace('\u066b','.').replace("\u066c","")
                .replaceAll("[\u061c\u200e\u200f]","");
            var normalized = new StringBuilder(q.length());
            for (char character : q.toCharArray()) {
                int digit = Character.digit(character,10);
                normalized.append(digit<0 ? character : (char) ('0'+digit));
            }
            q = normalized.toString();
        }

        boolean active() {
            return !q.isEmpty() || !filterBy.isEmpty() || !sortBy.isEmpty() || !rules.isEmpty();
        }

        String orderSuffix() {
            return "desc".equals(direction) ? " DESC NULLS LAST" : " ASC NULLS LAST";
        }
    }
    record OwnedSchedule(UUID tenant,UUID branch,UUID owner,Schedule schedule) { }
    record OwnedRun(UUID tenant,UUID branch,UUID owner,String recipient,Spec definition) { }
}
