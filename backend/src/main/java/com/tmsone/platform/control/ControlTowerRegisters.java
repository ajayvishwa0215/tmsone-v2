package com.tmsone.platform.control;

import static com.tmsone.platform.control.ControlTowerQueries.*;
import static com.tmsone.platform.settings.GridSqlRules.*;

import com.tmsone.platform.control.ControlTowerTypes.Freshness;
import com.tmsone.platform.control.ControlTowerTypes.Scope;
import com.tmsone.platform.settings.GridRules;
import com.tmsone.platform.settings.TenantFeatureFlags;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.PreparedStatementCallback;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ControlTowerRegisters {
    private static final Column REFERENCE = text("r.reference");
    private static final Column STATUS = text("r.status");
    private final NamedParameterJdbcTemplate jdbc;
    private final ControlTowerQueries queries;
    private final TenantFeatureFlags features;

    ControlTowerRegisters(NamedParameterJdbcTemplate jdbc, ControlTowerQueries queries, TenantFeatureFlags features) {
        this.jdbc = jdbc;
        this.queries = queries;
        this.features = features;
    }

    record Query(Integer page, Integer pageSize, String search, String searchColumn, String status,
                 String sort, String direction, String filters, String delay,
                 @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                 String alertGroup, String alertKinds, String alertSeverity) { }

    record Page(Freshness freshness, String kind, long total, int page, int pageSize, List<Map<String,Object>> rows) { }

    private record Selection(String count, String rows, String exportFrom, String order,
                             MapSqlParameterSource parameters, Map<String,Column> columns) { }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page page(Scope scope, String kind, Query query) {
        int page = query.page() == null ? 1 : query.page();
        int size = query.pageSize() == null ? 25 : query.pageSize();
        if (page < 1 || size < 1 || size > 200) throw invalid("Choose a valid page and page size");
        Selection selection = selection(scope, kind, query);
        long total = count(selection);
        int selected = (int) Math.min(page, Math.max(1, (total + size - 1) / size));
        var args = selection.parameters().addValue("pageSize", size).addValue("pageOffset", (selected - 1L) * size);
        var rows = total == 0 ? List.<Map<String,Object>>of() : queries.rows(scope, args, selection.rows());
        return new Page(scope.freshness(), kind, total, selected, size, rows);
    }

    @Transactional(readOnly = true)
    public long exportCount(Scope scope, String kind, Query query, List<String> columns) {
        Selection selection = selection(scope, kind, query);
        columns.forEach(key -> column(selection.columns(), key));
        return count(selection);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void export(Scope scope, String kind, Query query, List<String> columns, long maxRows,
                       Consumer<List<String>> rowWriter) {
        Selection selection = selection(scope, kind, query);
        if (count(selection) > maxRows) throw invalid("Narrow the filters before exporting this dashboard register");
        String fields = String.join(",", columns.stream().map(key -> column(selection.columns(), key).expression()).toList());
        jdbc.execute("SELECT " + fields + selection.exportFrom() + " ORDER BY " + selection.order(),
            selection.parameters(), (PreparedStatementCallback<Void>) statement -> {
                statement.setFetchSize(500);
                try (var result = statement.executeQuery()) {
                    while (result.next()) {
                        List<String> row = new ArrayList<>(columns.size());
                        for (int i = 1; i <= columns.size(); i++) {
                            String value = result.getString(i);
                            row.add(value == null ? "" : value);
                        }
                        rowWriter.accept(row);
                    }
                }
                return null;
            });
    }

    private long count(Selection selection) {
        return jdbc.queryForObject(selection.count(), selection.parameters(), Long.class);
    }

    private Selection selection(Scope scope, String kind, Query query) {
        if (query.date() != null && (query.date().isBefore(scope.today().minusDays(29)) || query.date().isAfter(scope.today()))) {
            throw invalid("Choose a date in the last 30 branch days");
        }
        boolean alerts = "alerts".equals(kind);
        String group = clean(query.alertGroup()).toUpperCase(Locale.ROOT);
        String kinds = clean(query.alertKinds()).toUpperCase(Locale.ROOT);
        String severity = clean(query.alertSeverity()).toUpperCase(Locale.ROOT);
        if (!alerts && !(group.isEmpty() && kinds.isEmpty() && severity.isEmpty())) throw invalid("Choose a dashboard exception register");
        var source = alerts ? alertSource(scope,group,kinds) : registerSource(kind, query.date() != null);
        require(scope, source.permission());
        Map<String,Column> columns = columns(kind);
        var args = scope.sql();
        if (query.date() != null) args.addValue("from", query.date()).addValue("today", query.date());
        String delay = clean(query.delay()).toUpperCase(Locale.ROOT);
        if (!delay.isEmpty() && (!"live-trips".equals(kind) || !List.of("DELAYED","OTHER").contains(delay))) {
            throw invalid("Choose a valid delay filter");
        }
        String sourceSql = source.sql() + (delay.isEmpty() ? "" : " AND " + ("OTHER".equals(delay) ? " NOT " : "") + DELAYED);
        List<Object> values = new ArrayList<>();
        StringBuilder predicates = new StringBuilder(" WHERE true");
        if (!severity.isEmpty()) {
            if (!List.of("CRITICAL","HIGH","MEDIUM").contains(severity)) throw invalid("Choose a valid exception severity");
            predicates.append(" AND r.severity=?");
            values.add(severity);
        }
        String status = clean(query.status());
        if (!status.isEmpty()) {
            predicates.append(" AND lower(").append(column(columns, "status").expression()).append(")=?");
            values.add(GridRules.fold(status));
        }
        String search = clean(query.search());
        String searchColumn = clean(query.searchColumn());
        Column target = searchColumn.isEmpty() ? null : column(columns, searchColumn);
        if (!search.isEmpty()) {
            String pattern = "%" + GridRules.likeLiteral(GridRules.fold(search)) + "%";
            var searchColumns = target == null ? columns.values() : List.of(target);
            var searchTerms = searchColumns.stream().map(field -> like(field.expression(), values, pattern)).toList();
            predicates.append(" AND (").append(String.join(" OR ", searchTerms)).append(")");
        }
        var rules = GridRules.parse(query.filters());
        if (!rules.isEmpty()) {
            features.requireEnabled(scope.tenant(), TenantFeatureFlags.Feature.GRID_FILTERS);
            for (var rule : rules) appendRule(column(columns, rule.column()), rule, predicates, values);
        }
        bindRules(predicates, args, values);

        String sort = clean(query.sort());
        String direction = clean(query.direction()).toLowerCase(Locale.ROOT);
        if (!direction.isEmpty() && !List.of("asc","desc").contains(direction)) throw invalid("Choose a valid sort direction");
        String order = sort.isEmpty() ? source.order() : column(columns, sort).expression()
            + ("desc".equals(direction) ? " DESC" : " ASC") + " NULLS LAST,r.reference,r.id";
        String filtered = " FROM (" + sourceSql + ") r" + predicates;
        String countSql = "SELECT count(*)" + filtered;
        String rowsSql = "SELECT r.*" + filtered + " ORDER BY " + order + " LIMIT :pageSize OFFSET :pageOffset";

        // Keep the expensive per-trip joins after the page cut for the default dashboard order.
        if (values.isEmpty() && rules.isEmpty() && sort.isEmpty()) {
            String keys = keySource(kind, delay);
            if (keys != null) {
                countSql = "SELECT count(*) FROM (" + keys + ") keys";
                rowsSql = "WITH page AS MATERIALIZED (" + keys + " ORDER BY " + source.order()
                    + " LIMIT :pageSize OFFSET :pageOffset) SELECT r.* FROM (" + sourceSql
                    + " AND t.id IN (SELECT id FROM page)) r ORDER BY " + order;
            }
        }
        return new Selection(countSql, rowsSql, filtered, order, args, columns);
    }

    private static RegisterSource alertSource(Scope scope,String group,String kinds) {
        if (!group.isEmpty() && !List.of("OPERATIONS","FLEET","COMMERCIAL").contains(group)) {
            throw invalid("Choose a valid exception group");
        }
        var allowedKinds = new HashSet<>(List.of(kinds.split(",")));
        var statements = ControlTowerAlerts.sources(scope,null).stream()
            .filter(source -> (group.isEmpty() || group.equals(source.group()))
                && (kinds.isEmpty() || allowedKinds.contains(source.kind())))
            .map(source -> """
                SELECT s.entity_id AS id,s.entity_id,s.trip_id,s.reference,s.subject,s.status,s.happened_at,s.quantity,s.severity,
                    '%s' AS kind,CASE s.severity WHEN 'CRITICAL' THEN 0 WHEN 'HIGH' THEN 1 ELSE 2 END AS priority
                FROM (%s) s
                """.formatted(source.kind(),source.sql())).toList();
        String sql = statements.isEmpty() ? """
            SELECT NULL::uuid AS id,NULL::uuid AS entity_id,NULL::uuid AS trip_id,NULL::text AS reference,NULL::text AS subject,
                NULL::text AS status,NULL::timestamp AS happened_at,NULL::bigint AS quantity,NULL::text AS severity,
                NULL::text AS kind,NULL::integer AS priority WHERE false
            """ : String.join(" UNION ALL ",statements);
        return new RegisterSource("control_tower.view",sql,"priority,happened_at NULLS LAST,reference,kind,id");
    }

    private static String keySource(String kind, String delay) {
        return switch (kind) {
            case "recent-trips" -> """
                SELECT t.id,t.updated_at FROM transport_trips t
                WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.status<>'CANCELLED'
                """;
            case "active-trips" -> "SELECT t.id,t.reference FROM transport_trips t" + MOVING_ROWS;
            case "delayed-trips" -> "SELECT t.id,t.reference " + TRIP_TIMING + MOVING_ROWS + " AND " + DELAYED;
            case "on-schedule" -> "SELECT t.id,t.reference " + TRIP_TIMING + MOVING_ROWS + " AND NOT " + DELAYED;
            case "live-trips" -> LIVE_KEYS + (delay.isEmpty() ? "" : " AND " + ("OTHER".equals(delay) ? " NOT " : "") + DELAYED);
            default -> null;
        };
    }

    private static void bindRules(StringBuilder sql, MapSqlParameterSource args, List<Object> values) {
        // The placeholders come only from GridSqlRules and the fixed expressions below.
        int after = 0;
        for (int i = 0; i < values.size(); i++) {
            int placeholder = sql.indexOf("?", after);
            String name = "gridValue" + i;
            sql.replace(placeholder, placeholder + 1, ":" + name);
            after = placeholder + name.length() + 1;
            args.addValue(name, values.get(i));
        }
    }

    private static Column column(Map<String,Column> columns, String name) {
        Column column = columns.get(name);
        if (column == null) throw invalid("Choose a valid dashboard register column");
        return column;
    }

    private static Map<String,Column> columns(String kind) {
        return switch (kind) {
            case "alerts" -> Map.of("reference",REFERENCE,"status",STATUS,"kind",text("r.kind"),
                "severity",text("r.severity"),"subject",text("r.subject"),"happenedAt",date("r.happened_at"));
            case "recent-trips" -> Map.of("reference", REFERENCE, "orderReference", text("r.order_reference"),
                "vehicleCode", text("r.vehicle_code"), "driverName", text("r.driver_name"),
                "route", text("coalesce(r.route_name,concat_ws(' → ',r.origin,r.destination))"));
            case "live-trips" -> Map.of("reference", REFERENCE, "status", STATUS,
                "vehicle", text("concat_ws(' · ',r.vehicle_code,r.driver_name)"), "lastStop", text("r.last_stop"),
                "nextStop", text("r.next_stop"), "progress", number("r.completed_stops"), "latestEta", date("r.latest_eta"));
            case "active-trips", "delayed-trips", "on-schedule" -> drillColumns(
                text("concat_ws(' · ',r.vehicle_code,r.driver_name,r.next_stop)"), date("r.latest_eta"));
            case "available-vehicles", "unavailable-vehicles", "busy-vehicles" -> drillColumns(
                text("concat_ws(' · ',r.subject,r.readiness_reason,r.equipment)"), date("r.blocking_due_on"));
            case "dispatch-orders", "unassigned-orders" -> drillColumns(
                text("concat_ws(' · ',concat_ws(' → ',r.pickup_location,r.delivery_location),r.trip_reference)"), date("r.pickup_at"));
            case "missing-pod" -> drillColumns(text("concat_ws(' → ',r.pickup_location,r.delivery_location)"), date("r.delivery_at"));
            case "workshop" -> drillColumns(text("concat_ws(' · ',r.subject,r.description)"), date("r.target_date"));
            case "issued-revenue" -> drillColumns(text("r.subject"), number("r.net_amount"));
            case "completed-trips" -> drillColumns(text("r.description"), date("r.delivery_at"));
            case "booked-pickups" -> drillColumns(text("concat_ws(' → ',r.pickup_location,r.delivery_location)"), date("r.pickup_at"));
            default -> throw invalid("Choose a valid dashboard register");
        };
    }

    private static Map<String,Column> drillColumns(Column support, Column schedule) {
        return Map.of("reference", REFERENCE, "status", STATUS, "support", support, "schedule", schedule);
    }
}
