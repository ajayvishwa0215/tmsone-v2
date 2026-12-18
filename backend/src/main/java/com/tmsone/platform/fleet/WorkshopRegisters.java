package com.tmsone.platform.fleet;

import static com.tmsone.platform.settings.GridSqlRules.*;

import com.tmsone.platform.settings.GridRules;
import com.tmsone.platform.settings.GridSqlRules.Column;
import com.tmsone.platform.settings.TenantFeatureFlags;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.jdbc.core.ColumnMapRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class WorkshopRegisters {
    private static final String DUE_SOON = """
        s.status='SCHEDULED' AND (s.due_date <= :today + 7 OR s.due_odometer_km - v.odometer_km <= 500)
        """.strip();
    private static final String VEHICLE_NAME = "concat_ws(' · ',v.code,v.name)";
    private static final String RESERVED = """
        coalesce((SELECT sum(r.remaining) FROM fleet_part_reservations r
            WHERE (r.tenant_id,r.branch_id,r.job_id)=(j.tenant_id,j.branch_id,j.id) AND r.status='ACTIVE'),0)
        """.strip();
    private static final String SPENT = """
        coalesce((SELECT sum(CASE m.movement_type WHEN 'ISSUE' THEN m.value_amount WHEN 'RETURN' THEN -m.value_amount ELSE 0 END)
            FROM fleet_stock_movements m WHERE (m.tenant_id,m.branch_id,m.job_id)=(j.tenant_id,j.branch_id,j.id)),0)
        """.strip();
    private static final String MOVEMENT_PART = "concat_ws(' · ',p.sku,p.description)";
    private static final String MOVEMENT_STORE = "concat_ws(' · ',w.name,a.bin)";
    private static final String MOVEMENT_VALUE = "(CASE WHEN m.movement_type='RETURN' THEN -m.value_amount ELSE m.value_amount END)";
    private static final List<String> JOB_SEARCH = List.of("j.code", "v.code", "v.name", "j.description",
        "j.breakdown_location", "j.mechanic", "j.workshop", "replace(j.category,'_',' ')");
    private static final Map<String, Column> JOB_COLUMNS = Map.of(
        "code", text("j.code"), "vehicle", text(VEHICLE_NAME), "category", text("j.category"),
        "targetDate", date("j.target_date"), "priority", text("j.priority"), "partsCost", number(SPENT),
        "reservedQuantity", number(RESERVED), "status", text("j.status"));
    private static final Set<String> JOB_STATES = Set.of("OPEN", "IN_PROGRESS", "WAITING_PARTS", "COMPLETED", "CANCELLED");
    private static final String JOB_PROJECTION = """
        j.id,j.code,j.status,j.category,j.description,j.priority,j.target_date,
        j.blocks_dispatch,j.breakdown_at,v.code AS vehicle_code,v.name AS vehicle_name,
        """ + SPENT + " AS parts_cost," + RESERVED + " AS reserved_quantity";

    enum Kind {
        JOBS("fleet_work_orders", "j", vehicleJoin("j"), JOB_PROJECTION,
            List.of(descending("j.opened_at"), descending("j.code")), JOB_COLUMNS, JOB_SEARCH, JOB_STATES),
        BREAKDOWNS("fleet_work_orders", "j", vehicleJoin("j"), JOB_PROJECTION,
            List.of(descending("j.opened_at"), descending("j.code")), JOB_COLUMNS, JOB_SEARCH, JOB_STATES),
        SCHEDULES("fleet_service_schedules", "s", vehicleJoin("s"), """
            s.id,s.code,s.status,s.package,s.due_date,s.due_odometer_km,s.bay,v.code AS vehicle_code,v.name AS vehicle_name,
            (coalesce(s.due_date <= (now() AT TIME ZONE b.timezone)::date,false)
                OR coalesce(v.odometer_km >= s.due_odometer_km,false)) AS due_now
            """, List.of(new SortTerm("s.due_date", "ASC NULLS LAST"), descending("s.created_at"), descending("s.code")),
            Map.of("code", text("s.code"), "vehicle", text(VEHICLE_NAME), "package", text("s.package"),
                "dueDate", date("s.due_date"), "dueOdometerKm", number("s.due_odometer_km"), "bay", text("s.bay"),
                "status", text("s.status")),
            List.of("s.code", "v.code", "v.name", "s.workshop", "replace(s.package,'_',' ')"),
            Set.of("SCHEDULED", "CONVERTED", "CANCELLED")),
        MOVEMENTS("fleet_stock_movements", "m", """
            JOIN fleet_stock_balances a ON (a.tenant_id,a.branch_id,a.id)=(m.tenant_id,m.branch_id,m.balance_id)
            JOIN fleet_spare_parts p ON (p.tenant_id,p.branch_id,p.id)=(a.tenant_id,a.branch_id,a.part_id)
            JOIN fleet_stores w ON (w.tenant_id,w.branch_id,w.id)=(a.tenant_id,a.branch_id,a.store_id)
            """, """
            m.id,m.movement_type,m.quantity,m.value_amount,p.sku,p.description AS part_description,w.name AS store_name,a.bin
            """, List.of(descending("m.posted_date"), descending("m.created_at"), descending("m.id")),
            Map.of("part", text(MOVEMENT_PART), "movementType", text("m.movement_type"), "quantity", number("m.quantity"),
                "valueAmount", number(MOVEMENT_VALUE), "store", text(MOVEMENT_STORE)),
            List.of("p.sku", "p.description", "w.name", "a.bin", "replace(m.movement_type,'_',' ')"), Set.of());

        private final String relation, alias, joins, projection;
        private final List<SortTerm> defaultOrder;
        private final List<String> search;
        private final Map<String, Column> columns;
        private final Set<String> statuses;

        Kind(String relation, String alias, String joins, String projection, List<SortTerm> defaultOrder,
                Map<String, Column> columns, List<String> search, Set<String> statuses) {
            this.relation = relation;
            this.alias = alias;
            this.joins = joins;
            this.projection = projection;
            this.defaultOrder = defaultOrder;
            this.columns = columns;
            this.search = search;
            this.statuses = statuses;
        }

        Column column(String key) {
            Column column = columns.get(key);
            if (column == null) throw invalid("Choose a valid workshop column");
            return column;
        }

        private String from(boolean joined) {
            return " FROM " + relation + " " + alias + "\n" + (joined ? joins : "");
        }
    }

    record Query(Integer page, Integer pageSize, String search, String searchColumn, String status, String sort,
                 String direction, String filters, Boolean dueOnly) { }

    private record SortTerm(String expression, String direction) {
        String sql() { return expression + " " + direction; }
    }

    private record Selection(String where, List<Object> args, boolean joined, List<SortTerm> order, boolean joinedSort) {
        String orderSql() { return String.join(",", order.stream().map(SortTerm::sql).toList()); }
    }

    private final JdbcTemplate jdbc;
    private final WorkshopPartsStore store;
    private final TenantFeatureFlags features;

    WorkshopRegisters(JdbcTemplate jdbc, WorkshopPartsStore store, TenantFeatureFlags features) {
        this.jdbc = jdbc;
        this.store = store;
        this.features = features;
    }

    Map<String, Object> overview(WorkshopScope scope) {
        var today = store.today(scope);
        var jobs = store.list(scope, """
            SELECT count(*) FILTER (WHERE j.status IN ('OPEN','IN_PROGRESS','WAITING_PARTS')) AS open_jobs,
                count(DISTINCT (coalesce(j.workshop,''),j.bay)) FILTER (
                    WHERE j.bay IS NOT NULL AND j.status IN ('IN_PROGRESS','WAITING_PARTS')) AS active_bays,
                count(*) FILTER (WHERE j.breakdown_at >= :monthStart AND j.breakdown_at < :nextMonth) AS monthly_breakdowns
            FROM fleet_work_orders j WHERE j.tenant_id=:tenant AND j.branch_id=:branch
            """, "monthStart", today.withDayOfMonth(1).atStartOfDay(), "nextMonth", today.withDayOfMonth(1).plusMonths(1).atStartOfDay())
            .getFirst();
        var due = store.list(scope, "SELECT count(*) AS due_services FROM fleet_service_schedules s\n" + vehicleJoin("s")
            + " WHERE s.tenant_id=:tenant AND s.branch_id=:branch AND " + DUE_SOON, "today", today).getFirst();
        return Map.of("currency", store.currency(scope), "businessDate", today,
            "openJobs", jobs.get("openJobs"), "activeBays", jobs.get("activeBays"),
            "monthlyBreakdowns", jobs.get("monthlyBreakdowns"), "dueServices", due.get("dueServices"),
            "hasVehicles", store.list(scope, """
                SELECT EXISTS(SELECT 1 FROM transport_resources
                    WHERE tenant_id=:tenant AND branch_id=:branch AND kind IN ('VEHICLE','TRAILER')) AS has_vehicles
                """).getFirst().get("hasVehicles"));
    }

    Map<String, Object> formOptions(WorkshopScope scope, boolean breakdown) {
        return Map.of("vehicles", store.assets(scope, false), "drivers", breakdown ? store.assets(scope, true) : List.of(),
            "activeTrips", breakdown ? store.activeTrips(scope) : List.of());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> page(WorkshopScope scope, Kind kind, UUID jobId, Query query) {
        int page = query.page() == null ? 1 : query.page();
        int size = query.pageSize() == null ? 25 : query.pageSize();
        if (page < 1 || size < 1 || size > 200) throw invalid("Choose a valid page and page size");
        Selection selection = select(scope, kind, jobId, query);
        long total = count(kind, selection);
        int selected = (int) Math.min(page, Math.max(1, (total + size - 1) / size));
        List<Object> args = new ArrayList<>(selection.args());
        args.add(size);
        args.add((long) (selected - 1) * size);
        var rows = total == 0 ? List.of() : jdbc.queryForList(pageSql(kind, selection), args.toArray()).stream()
            .map(WorkshopPartsStore::camelRow).toList();
        return Map.of("rows", rows, "total", total, "page", selected, "pageSize", size);
    }

    @Transactional(readOnly = true)
    public long exportCount(WorkshopScope scope, Kind kind, UUID jobId, Query query) {
        return count(kind, select(scope, kind, jobId, query));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void export(WorkshopScope scope, Kind kind, UUID jobId, Query query, long limit, Consumer<Map<String, Object>> row) {
        Selection selection = select(scope, kind, jobId, query);
        if (count(kind, selection) > limit) throw invalid("Narrow the filters before exporting this register");
        String sql = "SELECT " + kind.projection + kind.from(true) + scheduleBranchJoin(kind)
            + selection.where() + " ORDER BY " + selection.orderSql();
        var mapper = new ColumnMapRowMapper();
        jdbc.query(connection -> {
            var statement = connection.prepareStatement(sql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
            statement.setFetchSize(500);
            for (int index = 0; index < selection.args().size(); index++) statement.setObject(index + 1, selection.args().get(index));
            return statement;
        }, (RowCallbackHandler) result -> row.accept(WorkshopPartsStore.camelRow(mapper.mapRow(result, 0))));
    }

    private long count(Kind kind, Selection selection) {
        Long count = jdbc.queryForObject("SELECT count(*)" + kind.from(selection.joined())
            + selection.where(), Long.class, selection.args().toArray());
        return count == null ? 0 : count;
    }

    private String pageSql(Kind kind, Selection selection) {
        var orderedColumns = new ArrayList<String>();
        var outerOrder = new ArrayList<String>();
        for (SortTerm order : selection.order()) {
            String key = "value_" + orderedColumns.size();
            orderedColumns.add(order.expression() + " AS " + key);
            outerOrder.add("page." + key + " " + order.direction());
        }
        return "WITH page AS MATERIALIZED (SELECT " + kind.alias + ".id," + String.join(",", orderedColumns)
            + kind.from(selection.joined() || selection.joinedSort()) + selection.where()
            + " ORDER BY " + selection.orderSql() + " LIMIT ? OFFSET ?) SELECT " + kind.projection
            + " FROM page JOIN " + kind.relation + " " + kind.alias + " ON " + kind.alias + ".id=page.id\n"
            + kind.joins + scheduleBranchJoin(kind) + " ORDER BY " + String.join(",", outerOrder);
    }

    private Selection select(WorkshopScope scope, Kind kind, UUID jobId, Query query) {
        String alias = kind.alias;
        var where = new StringBuilder(" WHERE " + alias + ".tenant_id=? AND " + alias + ".branch_id=?");
        List<Object> args = new ArrayList<>(List.of(scope.tenantId(), scope.branchId()));
        if (kind == Kind.BREAKDOWNS) where.append(" AND j.breakdown_at IS NOT NULL");
        if (kind == Kind.MOVEMENTS) {
            where.append(" AND m.job_id=?");
            args.add(jobId);
        }
        boolean joined = Boolean.TRUE.equals(query.dueOnly());
        if (joined) {
            if (kind != Kind.SCHEDULES) throw invalid("Due soon only applies to preventive schedules");
            where.append(" AND (").append(DUE_SOON.replace(":today", "?")).append(')');
            args.add(store.today(scope));
        }
        String status = clean(query.status());
        if (!status.isEmpty()) {
            if (!kind.statuses.contains(status)) throw invalid("Choose a valid workshop status");
            where.append(" AND ").append(alias).append(".status=?");
            args.add(status);
        }
        String term = clean(query.search());
        String searchColumn = clean(query.searchColumn());
        Column field = searchColumn.isEmpty() ? null : kind.column(searchColumn);
        if (!term.isEmpty()) {
            String pattern = "%" + GridRules.likeLiteral(GridRules.fold(term)) + "%";
            where.append(" AND (");
            if (field == null) {
                where.append(String.join(" OR ", kind.search.stream().map(expression -> like(expression, args, pattern)).toList()));
                joined = true;
            } else {
                where.append(like(field.expression(), args, pattern));
                joined |= needsJoin(kind, searchColumn);
            }
            where.append(')');
        }
        var rules = GridRules.parse(query.filters());
        if (!rules.isEmpty()) features.requireEnabled(scope.tenantId(), TenantFeatureFlags.Feature.GRID_FILTERS);
        for (var rule : rules) {
            appendRule(kind.column(rule.column()), rule, where, args);
            joined |= needsJoin(kind, rule.column());
        }
        String sort = clean(query.sort());
        String direction = clean(query.direction());
        if (!Set.of("", "asc", "desc").contains(direction)) throw invalid("Choose a valid sort direction");
        boolean joinedSort = false;
        List<SortTerm> order = kind.defaultOrder;
        if (!sort.isEmpty()) {
            var key = new SortTerm(kind.column(sort).expression(), "desc".equals(direction) ? "DESC NULLS LAST" : "ASC NULLS LAST");
            var secondary = descending(kind == Kind.MOVEMENTS ? "m.id" : alias + ".code");
            order = "code".equals(sort) ? List.of(key) : List.of(key, secondary);
            joinedSort = needsJoin(kind, sort);
        }
        return new Selection(where.toString(), args, joined, order, joinedSort);
    }

    private static boolean needsJoin(Kind kind, String key) {
        return "vehicle".equals(key) || (kind == Kind.MOVEMENTS && Set.of("part", "store").contains(key));
    }

    private static SortTerm descending(String expression) {
        return new SortTerm(expression, "DESC");
    }

    private static String scheduleBranchJoin(Kind kind) {
        return kind == Kind.SCHEDULES ? " JOIN branches b ON (b.tenant_id,b.id)=(s.tenant_id,s.branch_id)\n" : "";
    }

    private static String vehicleJoin(String alias) {
        return "JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=("
            + alias + ".tenant_id," + alias + ".branch_id," + alias + ".vehicle_id)\n";
    }
}
