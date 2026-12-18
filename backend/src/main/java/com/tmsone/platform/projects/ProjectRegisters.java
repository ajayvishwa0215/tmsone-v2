package com.tmsone.platform.projects;

import static com.tmsone.platform.settings.GridSqlRules.appendRule;
import static com.tmsone.platform.settings.GridSqlRules.clean;
import static com.tmsone.platform.settings.GridSqlRules.date;
import static com.tmsone.platform.settings.GridSqlRules.invalid;
import static com.tmsone.platform.settings.GridSqlRules.like;
import static com.tmsone.platform.settings.GridSqlRules.number;
import static com.tmsone.platform.settings.GridSqlRules.text;

import com.tmsone.platform.settings.GridRules;
import com.tmsone.platform.settings.GridSqlRules.Column;
import com.tmsone.platform.settings.TenantFeatureFlags;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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
class ProjectRegisters {
    private static final Set<String> STATUSES = Set.of("SCHEDULED","IN_PROGRESS","COMPLETED","CANCELLED");
    private static final String BE = "(p.details->>'beCode')";
    private static final String BL = "(p.details->>'blCode')";
    private static final String JOB_COUNT = """
        (SELECT count(*) FROM transport_project_jobs pj
        WHERE (pj.tenant_id,pj.branch_id,pj.project_id)=(p.tenant_id,p.branch_id,p.id) AND pj.status<>'CANCELLED')
        """.strip();
    private static final String VEHICLE = "(v.code || ' · ' || v.name)";
    private static final String QUANTITY = "((j.totals->>'quantity')::numeric)";
    private static final String COST = "((j.totals->>'totalCost')::numeric)";
    private static final String BILLING_JOINS = """
        LEFT JOIN commercial_invoice_orders io ON (io.tenant_id,io.branch_id,io.order_id)=(j.tenant_id,j.branch_id,j.order_id) AND io.active
        LEFT JOIN commercial_invoices i ON (i.tenant_id,i.branch_id,i.id)=(io.tenant_id,io.branch_id,io.invoice_id)
        """;
    private static final Column INVOICE = text("i.reference");
    private static final ColumnMapRowMapper ROW = new ColumnMapRowMapper();

    enum Kind {
        PROJECTS("transport_projects", "p", "bookingDate", """
            JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(p.tenant_id,p.branch_id,p.customer_id)
            """, """
            p.id,p.reference,p.name,p.project_type AS "projectType",c.name AS "customerName",p.booking_date AS "bookingDate",
            p.status,p.details->>'beCode' AS "beCode",p.details->>'blCode' AS "blCode",
            """ + JOB_COUNT + " AS \"jobCount\"",
            Map.of("reference", text("p.reference"), "projectType", text("p.project_type"), "customerName", text("c.name"),
                "bookingDate", date("p.booking_date"), "beCode", text(BE), "blCode", text(BL), "jobCount", number(JOB_COUNT),
                "status", text("p.status")),
            List.of("p.reference","p.name","c.name","p.quotation_reference",BE,BL), Set.of("customerName")),
        JOBS("transport_project_jobs", "j", "startAt", """
            LEFT JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.id)=(j.tenant_id,j.branch_id,j.order_id)
            LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(j.tenant_id,j.branch_id,COALESCE(j.trip_id,o.trip_id))
            LEFT JOIN transport_project_containers m ON (m.tenant_id,m.branch_id,m.project_id,m.id)=(j.tenant_id,j.branch_id,j.project_id,j.container_id)
            LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(j.tenant_id,j.branch_id,NULLIF(j.details->>'vehicleId','')::uuid)
            """, """
            j.id,j.reference,j.status,j.project_id AS "projectId",j.start_at AS "startAt",
            m.container_number AS "containerNumber",v.code || ' · ' || v.name AS "vehicleName",
            j.delivery_order_reference AS "deliveryOrderReference",j.order_id AS "orderId",o.reference AS "orderReference",
            t.id AS "tripId",t.reference AS "tripReference",
            (j.totals->>'quantity')::numeric AS quantity,(j.totals->>'totalCost')::numeric AS "totalCost"
            """,
            Map.of("reference", text("j.reference"), "startAt", date("j.start_at"), "containerNumber", text("m.container_number"),
                "vehicleName", text(VEHICLE), "deliveryOrderReference", text("j.delivery_order_reference"),
                "orderReference", text("o.reference"), "tripReference", text("t.reference"), "quantity", number(QUANTITY),
                "totalCost", number(COST), "status", text("j.status")),
            List.of("j.reference","m.container_number","j.delivery_order_reference",VEHICLE,"o.reference","t.reference"),
            Set.of("containerNumber", "vehicleName", "orderReference", "tripReference", "invoiceReference")),
        CONTAINERS("transport_project_containers","m","containerNumber","""
            LEFT JOIN transport_project_jobs j ON (j.tenant_id,j.branch_id,j.project_id,j.container_id)=(m.tenant_id,m.branch_id,m.project_id,m.id)
              AND j.status<>'CANCELLED'
            ""","""
            m.id,m.container_number AS "containerNumber",m.seal_number AS "sealNumber",m.size_ft AS "sizeFt",
            m.container_type AS "containerType",m.commodity,j.reference AS "assignedJobReference"
            """,Map.of("containerNumber",text("m.container_number"),"sealNumber",text("m.seal_number"),
                "sizeFt",number("m.size_ft"),"containerType",text("m.container_type"),"commodity",text("m.commodity"),
                "assignedJobReference",text("j.reference")),
            List.of("m.container_number","m.seal_number","m.container_type","m.commodity","j.reference"),Set.of("assignedJobReference"));

        final String table;
        final String alias;
        final String defaultSort;
        final String joins;
        final String projection;
        final Map<String, Column> columns;
        final List<String> searchable;
        final Set<String> joinedColumns;

        Kind(String table, String alias, String defaultSort, String joins, String projection, Map<String, Column> columns,
             List<String> searchable, Set<String> joinedColumns) {
            this.table = table;
            this.alias = alias;
            this.defaultSort = defaultSort;
            this.joins = joins;
            this.projection = projection;
            this.columns = columns;
            this.searchable = searchable;
            this.joinedColumns = joinedColumns;
        }

        Column column(String key, boolean billing) {
            if (billing && key.equals("invoiceReference")) return INVOICE;
            var column = columns.get(key);
            if (column == null) throw invalid("Choose a valid register column");
            return column;
        }

        String joins(boolean billing) { return joins + (billing ? BILLING_JOINS : ""); }
        String projection(boolean billing) { return projection + (billing ? ",i.reference AS \"invoiceReference\"" : ""); }
        String tie(String direction) { return alias + (this == CONTAINERS ? ".container_number" : ".reference") + direction; }
    }

    record Query(Integer page, Integer pageSize, String search, String searchColumn, String status, String sort,
                 String direction, String filters, UUID customerId) { }
    record Page(List<Map<String,Object>> rows, long total, int page, int pageSize) { }

    private record Selection(Kind kind, boolean billing, String where, List<Object> args, boolean predicateJoin,
                             String sortColumn, String direction, boolean orderJoin, String order) {
        String from(boolean joined) {
            return " FROM " + kind.table + " " + kind.alias + " " + (joined ? kind.joins(billing) : "");
        }

        String countQuery() { return "SELECT count(*)" + from(predicateJoin) + where; }

        String pageQuery() {
            String alias = kind.alias;
            return "WITH page AS MATERIALIZED (SELECT " + alias + ".id," + kind.tie("") + " AS tie_value," + sortColumn
                + " AS sort_value" + from(predicateJoin || orderJoin) + where + order + " LIMIT ? OFFSET ?) "
                + "SELECT " + kind.projection(billing) + " FROM page JOIN " + kind.table + " " + alias + " ON "
                + alias + ".id=page.id " + kind.joins(billing) + " ORDER BY page.sort_value" + direction
                + " NULLS LAST,page.tie_value" + direction;
        }

        String exportQuery() { return "SELECT " + kind.projection(billing) + from(true) + where + order; }
    }

    private final JdbcTemplate jdbc;
    private final TenantFeatureFlags features;

    ProjectRegisters(JdbcTemplate jdbc, TenantFeatureFlags features) {
        this.jdbc = jdbc;
        this.features = features;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page page(ProjectStore.Scope scope, Kind kind, UUID project, Query query, boolean billing) {
        int page = query.page() == null ? 1 : query.page();
        int pageSize = query.pageSize() == null ? 25 : query.pageSize();
        if (page < 1 || pageSize < 1 || pageSize > 200) throw invalid("Choose a valid page and page size");
        var selection = selection(scope, kind, project, query, billing);
        long total = count(selection);
        int selectedPage = (int) Math.min(page, Math.max(1, (total + pageSize - 1) / pageSize));
        if (total == 0) return new Page(List.of(),0,selectedPage,pageSize);
        var args = new ArrayList<>(selection.args());
        args.add(pageSize);
        args.add((long) (selectedPage - 1) * pageSize);
        return new Page(jdbc.query(selection.pageQuery(), ROW, args.toArray()),total,selectedPage,pageSize);
    }

    @Transactional(readOnly = true)
    public long exportCount(ProjectStore.Scope scope, Kind kind, UUID project, Query query, boolean billing) {
        return count(selection(scope, kind, project, query, billing));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void export(ProjectStore.Scope scope, Kind kind, UUID project, Query query, boolean billing, long limit,
                       Consumer<Map<String,Object>> consumer) {
        Selection selection = selection(scope, kind, project, query, billing);
        if (count(selection) > limit) throw invalid("Narrow the filters before exporting this register");
        jdbc.query(connection -> {
            PreparedStatement statement = connection.prepareStatement(selection.exportQuery());
            statement.setFetchSize(500);
            for (int index = 0; index < selection.args().size(); index++) statement.setObject(index + 1, selection.args().get(index));
            return statement;
        }, (RowCallbackHandler) row -> consumer.accept(ROW.mapRow(row, 0)));
    }

    private long count(Selection selection) {
        Long count = jdbc.queryForObject(selection.countQuery(), Long.class, selection.args().toArray());
        return count == null ? 0L : count;
    }

    private Selection selection(ProjectStore.Scope scope, Kind kind, UUID project, Query query, boolean billing) {
        String alias = kind.alias;
        var where = new StringBuilder(" WHERE ").append(alias).append(".tenant_id=? AND ").append(alias).append(".branch_id=?");
        var args = new ArrayList<Object>(List.of(scope.tenantId(),scope.branchId()));
        if (project != null) {
            where.append(" AND ").append(alias).append(".project_id=?");
            args.add(project);
            if (kind == Kind.CONTAINERS) where.append(" AND m.active");
        } else if (query.customerId() != null) {
            where.append(" AND p.customer_id=?");
            args.add(query.customerId());
        }
        String status = clean(query.status()).toUpperCase(Locale.ROOT);
        boolean predicateJoin = "INVOICED".equals(status) && billing;
        if (predicateJoin) where.append(" AND i.id IS NOT NULL");
        else if (!status.isEmpty()) {
            if (kind == Kind.CONTAINERS || !STATUSES.contains(status)) throw invalid("Choose a valid register status");
            where.append(" AND ").append(alias).append(".status=?");
            args.add(status);
        }
        String search = clean(query.search());
        String searchKey = clean(query.searchColumn());
        Column searchColumn = searchKey.isEmpty() ? null : kind.column(searchKey,billing);
        if (!search.isEmpty()) {
            String pattern = "%" + GridRules.likeLiteral(GridRules.fold(search)) + "%";
            if (searchColumn != null) {
                where.append(" AND ").append(like(searchColumn.expression(),args,pattern));
                predicateJoin |= kind.joinedColumns.contains(searchKey);
            } else {
                var terms = new ArrayList<String>();
                for (String field : kind.searchable) terms.add(like(field,args,pattern));
                if (billing) terms.add(like(INVOICE.expression(),args,pattern));
                where.append(" AND (").append(String.join(" OR ",terms)).append(")");
                predicateJoin = true;
            }
        }
        List<GridRules.Rule> rules = GridRules.parse(query.filters());
        if (!rules.isEmpty()) {
            features.requireEnabled(scope.tenantId(), TenantFeatureFlags.Feature.GRID_FILTERS);
            for (var rule : rules) {
                appendRule(kind.column(rule.column(),billing),rule,where,args);
                predicateJoin |= kind.joinedColumns.contains(rule.column());
            }
        }
        String sort = clean(query.sort());
        String sortKey = sort.isEmpty() ? kind.defaultSort : sort;
        String sortColumn = kind.column(sortKey,billing).expression();
        String direction = switch (clean(query.direction()).toLowerCase(Locale.ROOT)) {
            case "asc" -> " ASC";
            case "desc" -> " DESC";
            case "" -> kind == Kind.CONTAINERS ? " ASC" : " DESC";
            default -> throw invalid("Choose a valid sort direction");
        };
        String primaryOrder = sortColumn + direction;
        String order = " ORDER BY " + primaryOrder + (primaryOrder.equals(kind.tie(direction)) ? "" :
            (direction.equals(" ASC") || !sort.isEmpty() ? " NULLS LAST" : "") + "," + kind.tie(direction));
        return new Selection(kind,billing,where.toString(),args,predicateJoin,sortColumn,direction,
            kind.joinedColumns.contains(sortKey),order);
    }
}
