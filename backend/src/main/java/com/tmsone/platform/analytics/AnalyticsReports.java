package com.tmsone.platform.analytics;

import static com.tmsone.platform.analytics.AnalyticsReportCatalog.*;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AnalyticsReports {
    private static final BigDecimal MIN_SCENARIO_ADJUSTMENT = BigDecimal.valueOf(-100);
    private static final BigDecimal MAX_SCENARIO_ADJUSTMENT = BigDecimal.valueOf(1000);
    private final TenantAccess access;
    private final NamedParameterJdbcTemplate db;

    AnalyticsReports(TenantAccess access, NamedParameterJdbcTemplate db) {
        this.access = access;
        this.db = db;
    }

    Scope scope(CurrentUser user, UUID tenant, UUID branch) {
        access.requireBranchPermission(user,tenant,branch,"analytics.view");
        var grants = Set.copyOf(access.grantsFor(user,tenant).permissionKeys());
        return db.queryForObject("""
            SELECT b.timezone,t.currency,EXISTS (
                SELECT 1 FROM tenant_memberships m
                JOIN digital_partner_accounts p ON (p.tenant_id,p.membership_id)=(m.tenant_id,m.id)
                WHERE m.tenant_id=b.tenant_id AND m.user_id=:owner AND m.status='ACTIVE'
            ) AS partner_link FROM branches b JOIN tenants t ON t.id=b.tenant_id
            WHERE b.tenant_id=:tenant AND b.id=:branch
            """, new MapSqlParameterSource("tenant",tenant).addValue("branch",branch).addValue("owner",user.id()),
            (rs,n) -> {
                if (rs.getBoolean("partner_link")) throw forbidden();
                return new Scope(tenant,branch,user.id(),ZoneId.of(rs.getString(1)),rs.getString(2).strip(),grants);
            });
    }

    public void requireRecordHistory(CurrentUser user, UUID tenant, UUID branch, String kind, UUID id) {
        var scope = scope(user, tenant, branch);
        String table = switch (kind) {
            case "REPORT_VIEW" -> "analytics_saved_views";
            case "REPORT_SCHEDULE" -> "analytics_report_schedules";
            case "REPORT_RUN" -> "analytics_report_runs";
            default -> throw missing();
        };
        String source = db.query("""
            SELECT definition->>'source' FROM %s
            WHERE tenant_id=:tenant AND branch_id=:branch AND owner_id=:owner AND id=:id
            """.formatted(table), params(scope).addValue("id", id),
            rs -> rs.next() ? rs.getString(1) : null);
        if (source == null) throw missing();
        authorized(scope, source, false);
    }

    Scope ownerScope(UUID user, UUID tenant, UUID branch) {
        CurrentUser actor = db.query("""
            SELECT id,username,display_name,is_platform_admin,status,auth_revision
            FROM app_users WHERE id=:id AND status='ACTIVE'
            """, new MapSqlParameterSource("id",user), rs -> rs.next()
            ? new CurrentUser(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),null,rs.getBoolean(4),rs.getString(5),rs.getLong(6))
            : null);
        if (actor==null) throw forbidden();
        return scope(actor,tenant,branch);
    }

    List<Report> catalog(Scope scope) {
        return REPORTS.stream().filter(report -> report.permission()==null || scope.grants().contains(report.permission())).toList();
    }

    public static List<String> permittedSourceIds(Set<String> permissions) {
        return REPORTS.stream().filter(report -> report.permission()==null || permissions.contains(report.permission()))
            .map(Report::id).toList();
    }

    List<Lookup> customers(Scope scope) {
        if (catalog(scope).stream().noneMatch(Report::customer)) return List.of();
        return options(scope,"""
            SELECT id,code,name FROM transport_customers WHERE tenant_id=:tenant AND branch_id=:branch ORDER BY name,id
            """);
    }

    List<Lookup> vehicles(Scope scope) {
        if (catalog(scope).stream().noneMatch(Report::vehicle)) return List.of();
        return options(scope,"""
            SELECT id,code,name FROM transport_resources
            WHERE tenant_id=:tenant AND branch_id=:branch AND kind IN ('VEHICLE','TRAILER') ORDER BY code,id
            """);
    }

    private List<Lookup> options(Scope scope, String query) {
        return db.query(query,params(scope),(rs,n) -> new Lookup(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3)));
    }

    Report authorized(Scope scope, String source, boolean export) {
        Report report = find(source);
        if (report.permission()!=null && !scope.grants().contains(report.permission())) throw forbidden();
        if (export && !canExport(scope,report)) throw forbidden();
        return report;
    }

    boolean canExport(Scope scope, Report report) {
        return scope.grants().contains("analytics.export") && (report.permission()==null
            || ("settings.view".equals(report.permission()) ? scope.grants().contains("settings.view")
                : scope.grants().contains(report.permission().replace(".view",".export"))));
    }

    Spec validate(Scope scope, Spec input) {
        if (input == null || input.source()==null || input.source().isBlank()) throw invalid("Select a report source");
        Report report = authorized(scope,input.source(),false);
        var keys = report.columns().stream().map(Column::key).toList();
        var chosen = input.columns() == null ? keys : input.columns();
        if (chosen.isEmpty() || chosen.size() > keys.size() || new HashSet<>(chosen).size()!=chosen.size() || !keys.containsAll(chosen)) {
            throw invalid("Choose distinct columns available for this report");
        }
        var from = report.dated()? date(input.from()) : null;
        var to = report.dated()? date(input.to()) : null;
        if (report.dated() && (from==null || to==null || from.getYear()<1900 || to.getYear()>9999
                || from.isAfter(to) || ChronoUnit.DAYS.between(from,to)>365)) {
            throw invalid("Enter a valid date range of up to 366 days");
        }
        if (input.customerId()!=null && !report.customer() || input.vehicleId()!=null && !report.vehicle()) {
            throw invalid("The selected report does not support these filters");
        }
        if (input.groupBy()!=null && !input.groupBy().isBlank()
                && report.columns().stream().noneMatch(c -> c.key().equals(input.groupBy())
                    && Set.of("TEXT","DATE").contains(c.kind()))) {
            throw invalid("Select a supported text or date dimension");
        }
        String group = input.groupBy()==null || input.groupBy().isBlank() ? null : input.groupBy();
        if (group!=null && !chosen.contains(group)) throw invalid("Include the selected grouping column");
        if (group!=null && chosen.stream().anyMatch(key -> !key.equals(group) && report.columns().stream()
                    .anyMatch(c -> c.key().equals(key) && !groupableMeasure(c)))) {
            throw invalid("Choose the grouping column and supported measures");
        }
        BigDecimal scenarioRevenuePct = input.scenarioRevenuePct();
        BigDecimal scenarioCostPct = input.scenarioCostPct();
        if (WHAT_IF_MARGIN.equals(report.id())) {
            scenarioRevenuePct = scenarioAdjustment(scenarioRevenuePct);
            scenarioCostPct = scenarioAdjustment(scenarioCostPct);
        } else if (scenarioRevenuePct!=null || scenarioCostPct!=null) {
            throw invalid("Revenue and cost adjustments are available for the what-if margin report");
        }
        return new Spec(input.source(),chosen,from==null?null:from.toString(),to==null?null:to.toString(),
            input.customerId(),input.vehicleId(),group,scenarioRevenuePct,scenarioCostPct);
    }

    private static BigDecimal scenarioAdjustment(BigDecimal value) {
        if (value==null) return BigDecimal.ZERO;
        if (value.compareTo(MIN_SCENARIO_ADJUSTMENT)<0 || value.compareTo(MAX_SCENARIO_ADJUSTMENT)>0 || value.scale()>6) {
            throw invalid("Enter adjustments from -100 to 1000 percent with up to six decimal places");
        }
        return value;
    }

    private static boolean groupableMeasure(Column column) {
        return column.kind().equals("MONEY") || (column.kind().equals("NUMBER")
            && !Set.of("current_km","tread","wear").contains(column.key()));
    }

    StoredSnapshot calculate(Scope scope, Spec requested, UUID runId) {
        Spec spec = validate(scope,requested);
        Report report = find(spec.source());
        var keys = spec.columns();
        var columns = keys.stream().map(key -> report.columns().stream().filter(c -> c.key().equals(key)).findFirst().orElseThrow()).toList();
        var parameters = params(scope).addValue("zone",scope.zone().getId()).addValue("currency",scope.currency());
        if (WHAT_IF_MARGIN.equals(report.id())) {
            parameters.addValue("scenarioRevenuePct",spec.scenarioRevenuePct()).addValue("scenarioCostPct",spec.scenarioCostPct());
        }
        var conditions = new ArrayList<String>();
        if (report.dated()) {
            conditions.add("period_on BETWEEN :from AND :to");
            parameters.addValue("from",date(spec.from())).addValue("to",date(spec.to()));
        }
        if (spec.customerId()!=null) {
            conditions.add("c_id=:customer");
            parameters.addValue("customer",spec.customerId());
        }
        if (spec.vehicleId()!=null) {
            conditions.add("v_id=:vehicle");
            parameters.addValue("vehicle",spec.vehicleId());
        }
        String filter = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ",conditions);
        String fields = String.join(",",keys);
        String group = "";
        String order = report.dated() ? "period_on DESC," + keys.getFirst() : keys.getFirst();
        if (spec.groupBy()!=null) {
            String dimension = spec.groupBy();
            columns = columns.stream().map(column -> column.key().equals(dimension) ? column : aggregateColumn(column)).toList();
            fields = keys.stream().map(key -> key.equals(dimension) ? key : aggregate(key)).collect(java.util.stream.Collectors.joining(","));
            group = " GROUP BY " + dimension;
            order = dimension;
        }
        String rows = "SELECT " + fields + ", row_number() OVER (ORDER BY " + order + ") AS ordinal FROM ("
            + report.sql() + ") report_rows" + filter + group;
        String cells = keys.stream().map(key -> "CAST(" + key + " AS text)")
            .collect(java.util.stream.Collectors.joining(","));
        int count = db.update("""
            INSERT INTO analytics_report_run_rows(tenant_id,branch_id,run_id,ordinal,cells)
            SELECT :tenant,:branch,:run,ordinal,ARRAY[%s] FROM (%s) ordered_rows
            """.formatted(cells,rows), parameters.addValue("run",runId));
        return new StoredSnapshot(new Snapshot(columns,List.of(),false),count);
    }

    private static boolean average(String key) {
        return Set.of("utilization","duration_hours","unit_rate","surcharge","price","efficiency","cost_per_km",
            "margin","operating_ratio","on_time_pct","empty_pct","revenue_adjustment","cost_adjustment","projected_margin").contains(key);
    }

    private static String aggregate(String key) {
        return average(key) ? "round(avg(" + key + "),2) AS " + key : "sum(" + key + ") AS " + key;
    }

    private static Column aggregateColumn(Column c) {
        return new Column(c.key(),(average(c.key())?"Average ":"Total ")+c.title(),
            (average(c.key())?"متوسط ":"إجمالي ")+c.titleAr(),c.kind());
    }

    private static LocalDate date(String value) {
        if (value==null || value.isBlank()) return null;
        try { return LocalDate.parse(value); } catch (DateTimeParseException ex) { throw invalid("Invalid date"); }
    }

    static MapSqlParameterSource params(Scope scope) {
        return new MapSqlParameterSource("tenant",scope.tenant()).addValue("branch",scope.branch()).addValue("owner",scope.actor());
    }

    static ResponseStatusException invalid(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
    static ResponseStatusException missing() { return new ResponseStatusException(HttpStatus.NOT_FOUND,"Report record is unavailable"); }
    static ResponseStatusException forbidden() { return new ResponseStatusException(HttpStatus.FORBIDDEN,"Your role does not grant access to this report"); }

    record Scope(UUID tenant, UUID branch, UUID actor, ZoneId zone, String currency, Set<String> grants) { }
    record Lookup(UUID id,String code,String name) { }
    record Spec(String source,List<String> columns,String from,String to,UUID customerId,UUID vehicleId,String groupBy,
                BigDecimal scenarioRevenuePct,BigDecimal scenarioCostPct) { }
    record Snapshot(List<Column> columns,List<List<String>> rows,boolean truncated) { }
    record StoredSnapshot(Snapshot metadata, int rowCount) { }
}
