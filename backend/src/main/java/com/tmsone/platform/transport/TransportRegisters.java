package com.tmsone.platform.transport;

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
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Scoped list projections. Full order, load and trip records remain on the detail endpoints. */
@Service
class TransportRegisters {
    private static final int DEFAULT_PAGE_SIZE = 25;
    private static final int MAX_PAGE_SIZE = 200;
    private static final String TRIP_ACTIVE = "t.status IN ('DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED')";
    private static final String ORDERS_UNPLANNED = "o.status='BOOKED' AND o.load_id IS NULL AND o.trip_id IS NULL";
    private static final String LOADS_AVAILABLE = "l.status='PLANNED' AND " + activeLoadTrip("l") + " IS NULL";
    private static final String CUSTOMER_JOIN = """
        JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.customer_id)
        """;
    private static final String TRACKING_JOINS = CUSTOMER_JOIN + """
        LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(o.tenant_id,o.branch_id,o.trip_id)
        """ + resourceJoin("v", "t", "vehicle_id");
    private static final String TRACKING_VEHICLE = "(v.code || ' · ' || v.name)";
    private static final String LOAD_VEHICLE_JOIN = resourceJoin("v", "l", "vehicle_id");
    private static final String TRIP_RESOURCE_JOINS = resourceJoin("v", "t", "vehicle_id")
        + resourceJoin("d", "t", "driver_id") + resourceJoin("tr", "t", "trailer_id");
    private static final String TRIP_ORDERS = """
        FROM transport_trip_orders j JOIN transport_orders o
          ON (o.tenant_id,o.branch_id,o.id)=(j.tenant_id,j.branch_id,j.order_id)
        WHERE (j.tenant_id,j.branch_id,j.trip_id)=(t.tenant_id,t.branch_id,t.id)
        """;
    private static final String TRIP_STOPS = """
        FROM transport_stops s WHERE (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id)
        """;
    private static final String TRIP_ROUTE_NAME = """
        (SELECT r.route_name FROM transport_routes r WHERE (r.tenant_id,r.branch_id,r.trip_id)=(t.tenant_id,t.branch_id,t.id))
        """.strip();
    private static final String FIRST_ORDER = "(SELECT o.reference " + TRIP_ORDERS + " ORDER BY o.pickup_at,o.reference LIMIT 1)";
    private static final String FIRST_STOP = "(SELECT s.location " + TRIP_STOPS + " ORDER BY s.sequence LIMIT 1)";
    private static final String LAST_STOP = "(SELECT s.location " + TRIP_STOPS + " ORDER BY s.sequence DESC LIMIT 1)";
    private static final String TRIP_STOP_COUNT = "(SELECT count(*) " + TRIP_STOPS + ")";
    private static final String FIRST_BRANCH_ROUTE = "(CASE WHEN " + TRIP_STOP_COUNT + ">1 THEN concat_ws(' → ',"
        + FIRST_STOP + "," + LAST_STOP + ") ELSE " + TRIP_ROUTE_NAME + " END)";
    private static final String ORDER_ROUTE = "concat_ws(' → ',o.pickup_location,o.delivery_location)";
    private static final String LOAD_ORDER_COUNT = """
        (SELECT count(*) FROM transport_load_orders j WHERE (j.tenant_id,j.branch_id,j.load_id)=(l.tenant_id,l.branch_id,l.id))
        """.strip();

    enum Kind {
        ORDERS("transport_orders", "o", CUSTOMER_JOIN, """
            o.id,o.reference,o.status,o.created_at,o.customer_id,c.name AS customer_name,o.customer_reference,
            o.pickup_location,o.delivery_location,o.pickup_at,o.delivery_at,o.cargo_description,o.quantity,o.unit,
            o.weight_tonnes,o.equipment,o.service_type,o.rate,o.priority,o.pickup_contact,o.delivery_contact,o.load_id,o.trip_id
            """, Set.of("DRAFT", "BOOKED", "PLANNED", "DISPATCHED", "IN_TRANSIT", "DELAYED", "DELIVERED", "CLOSED", "CANCELLED"),
            Map.ofEntries(
                Map.entry("reference", text("o.reference")), Map.entry("customerName", text("c.name")),
                Map.entry("customerReference", text("o.customer_reference")), Map.entry("route", text(ORDER_ROUTE)),
                Map.entry("pickupLocation", text("o.pickup_location")), Map.entry("deliveryLocation", text("o.delivery_location")),
                Map.entry("cargoDescription", text("o.cargo_description")), Map.entry("weightTonnes", number("o.weight_tonnes")),
                Map.entry("equipment", text("o.equipment")), Map.entry("pickupAt", date("o.pickup_at")),
                Map.entry("deliveryAt", date("o.delivery_at")), Map.entry("rate", number("o.rate")),
                Map.entry("priority", text("o.priority")), Map.entry("status", text("o.status")),
                Map.entry("createdAt", date("o.created_at"))),
            List.of("o.reference", "c.name", "o.customer_reference", "o.pickup_location", "o.delivery_location", "o.cargo_description")),
        TRACKING("transport_orders", "o", TRACKING_JOINS, """
            o.id,o.reference,o.status,c.name AS customer_name,o.pickup_location,o.delivery_location,
            t.reference AS trip_reference,t.latest_eta,
            """ + TRACKING_VEHICLE + " AS vehicle_name",
            Set.of("DRAFT", "BOOKED", "PLANNED", "DISPATCHED", "IN_TRANSIT", "DELAYED", "DELIVERED", "CLOSED", "CANCELLED"),
            Map.of("reference", text("o.reference"), "customerName", text("c.name"),
                "route", text(ORDER_ROUTE), "tripReference", text("t.reference"), "vehicleName", text(TRACKING_VEHICLE),
                "latestEta", date("t.latest_eta"), "status", text("o.status"), "createdAt", date("o.created_at")),
            List.of("o.reference", "c.name", "t.reference", TRACKING_VEHICLE, "o.pickup_location", "o.delivery_location")),
        LOADS("transport_loads", "l", LOAD_VEHICLE_JOIN, """
            l.id,l.reference,l.created_at,l.name,l.status,l.vehicle_id,(v.code || ' · ' || v.name) AS vehicle_name,
            l.equipment,l.capacity_tonnes,l.total_weight_tonnes,l.total_quantity,l.total_rate,
            """ + LOAD_ORDER_COUNT + " AS order_count," + activeLoadTrip("l") + " AS trip_id",
            Set.of("PLANNED", "ASSIGNED", "CANCELLED"), Map.ofEntries(
                Map.entry("reference", text("l.reference")), Map.entry("name", text("l.name")),
                Map.entry("orderCount", number(LOAD_ORDER_COUNT)), Map.entry("totalWeightTonnes", number("l.total_weight_tonnes")),
                Map.entry("totalQuantity", number("l.total_quantity")), Map.entry("capacityTonnes", number("l.capacity_tonnes")),
                Map.entry("vehicleName", text("COALESCE(v.code || ' · ' || v.name,l.equipment)")), Map.entry("equipment", text("l.equipment")),
                Map.entry("totalRate", number("l.total_rate")), Map.entry("status", text("l.status")),
                Map.entry("createdAt", date("l.created_at"))),
            List.of("l.reference", "l.name", "v.code", "v.name", "l.equipment")),
        TRIPS("transport_trips", "t", TRIP_RESOURCE_JOINS, """
            t.id,t.reference,t.created_at,t.status,t.cargo_description,t.load_id,t.vehicle_id,
            (v.code || ' · ' || v.name) AS vehicle_name,(tr.code || ' · ' || tr.name) AS trailer_name,
            t.driver_id,d.name AS driver_name,t.planned_dispatch_at,t.latest_eta,
            """ + FIRST_ORDER + " AS first_order_reference, (SELECT count(*) " + TRIP_ORDERS + ") AS order_count,"
                + FIRST_STOP + " AS first_stop_location," + LAST_STOP + " AS last_stop_location,"
                + TRIP_STOP_COUNT + " AS stop_count," + TRIP_ROUTE_NAME + " AS route_name",
            Set.of("DRAFT", "PLANNED", "DISPATCHED", "IN_TRANSIT", "DELAYED", "DELIVERED", "CLOSED", "CANCELLED"),
            Map.ofEntries(Map.entry("reference", text("t.reference")), Map.entry("cargoDescription", text("t.cargo_description")),
                Map.entry("orderReference", text(FIRST_ORDER)), Map.entry("firstOrderReference", text(FIRST_ORDER)),
                Map.entry("vehicleName", text("v.code || ' · ' || v.name")), Map.entry("driverName", text("d.name")),
                Map.entry("route", text(FIRST_BRANCH_ROUTE)), Map.entry("routeName", text(TRIP_ROUTE_NAME)),
                Map.entry("plannedDispatchAt", date("t.planned_dispatch_at")), Map.entry("latestEta", date("t.latest_eta")),
                Map.entry("status", text("t.status")), Map.entry("createdAt", date("t.created_at"))),
            List.of("t.reference", "t.cargo_description", "v.code", "v.name", "d.name"));

        private final String relation, alias, joins, projection;
        private final Set<String> statuses;
        private final Map<String, Column> columns;
        private final List<String> searchFields;

        Kind(String relation, String alias, String joins, String projection, Set<String> statuses,
             Map<String, Column> columns, List<String> searchFields) {
            this.relation = relation;
            this.alias = alias;
            this.joins = joins;
            this.projection = projection;
            this.statuses = statuses;
            this.columns = columns;
            this.searchFields = searchFields;
        }

        static Kind fromPath(String path) {
            return switch (path) {
                case "orders" -> ORDERS;
                case "tracking" -> TRACKING;
                case "loads" -> LOADS;
                case "trips" -> TRIPS;
                default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Register not found");
            };
        }

        String from(boolean join) {
            return " FROM " + relation + " " + alias + "\n" + (join ? joins : "");
        }

        Column column(String name) {
            Column column = columns.get(name);
            if (column == null) throw invalid("Choose a valid register column");
            return column;
        }
    }

    record Query(Integer page, Integer pageSize, String search, String status, String sort, String direction,
                 Boolean activeOnly, Boolean eligibleOnly, Boolean unplanned, Boolean availableOnly,
                 String searchColumn, String filters, UUID loadId) { }

    private record Selection(String predicates, List<Object> parameters, String order, boolean joined,
                             String sortExpression, String direction, boolean joinedSort,
                             String statusPredicates, List<Object> statusParameters) {
        String countQuery(Kind kind) { return "SELECT count(*)" + kind.from(joined) + predicates; }
        String exportQuery(Kind kind) { return "SELECT " + kind.projection + kind.from(true) + predicates + order; }

        String pageQuery(Kind kind) {
            String alias = kind.alias;
            // Delay lookup joins and the trip/stop summaries until after the bounded page is selected.
            return "WITH page AS MATERIALIZED (SELECT " + alias + ".id," + alias + ".reference," + sortExpression
                + " AS sort_value" + kind.from(joined || joinedSort) + predicates + order + " LIMIT ? OFFSET ?) "
                + "SELECT " + kind.projection + " FROM page JOIN " + kind.relation + " " + alias + " ON " + alias
                + ".id=page.id\n" + kind.joins + " ORDER BY page.sort_value" + direction + ",page.reference" + direction;
        }
    }

    private final JdbcTemplate jdbc;
    private final TenantFeatureFlags features;

    TransportRegisters(JdbcTemplate jdbc, TenantFeatureFlags features) {
        this.jdbc = jdbc;
        this.features = features;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> register(TransportScope scope, Kind kind, Query query) {
        int page = query.page() == null ? 1 : query.page();
        int pageSize = query.pageSize() == null ? DEFAULT_PAGE_SIZE : query.pageSize();
        if (page < 1 || pageSize < 1 || pageSize > MAX_PAGE_SIZE) throw invalid("Choose a valid page and page size");
        Selection selection = selection(scope, kind, query);
        long total = count(kind, selection);
        int selectedPage = (int) Math.min(page, Math.max(1, (total + pageSize - 1) / pageSize));
        List<Object> parameters = new ArrayList<>(selection.parameters());
        parameters.add(pageSize);
        parameters.add((long) (selectedPage - 1) * pageSize);
        List<Map<String, Object>> rows = total == 0 ? List.of() : jdbc.query(selection.pageQuery(kind),
            (rs, n) -> TransportStore.readRow(rs), parameters.toArray());
        Map<String, Long> statuses = jdbc.query("SELECT status,count(*)" + kind.from(false) + selection.statusPredicates()
                + " GROUP BY status", rs -> {
                    var result = new java.util.LinkedHashMap<String, Long>();
                    while (rs.next()) result.put(rs.getString(1), rs.getLong(2));
                    return result;
                }, selection.statusParameters().toArray());
        Map<String, Long> summary = switch (kind) {
            case ORDERS -> query.loadId() == null ? Map.of("unplannedOrders", jdbc.queryForObject("SELECT count(*) FROM transport_orders o "
                + "WHERE o.tenant_id=? AND o.branch_id=? AND " + ORDERS_UNPLANNED, Long.class, scope.tenantId(), scope.branchId())) : Map.of();
            case LOADS -> Map.of("assignedLoads", statuses.getOrDefault("ASSIGNED", 0L));
            case TRACKING -> Map.of("awaitingAssignment", jdbc.queryForObject("SELECT count(*) FROM transport_orders "
                + "WHERE tenant_id=? AND branch_id=? AND status='BOOKED' AND trip_id IS NULL",
                Long.class, scope.tenantId(), scope.branchId()));
            case TRIPS -> Map.of();
        };
        return Map.of("rows", rows, "total", total, "page", selectedPage, "pageSize", pageSize, "statusCounts", statuses, "summary", summary);
    }

    @Transactional(readOnly = true)
    public long exportCount(TransportScope scope, Kind kind, Query query) {
        return count(kind, selection(scope, kind, query));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void export(TransportScope scope, Kind kind, Query query, long maxRows, Consumer<Map<String, Object>> row) {
        Selection selection = selection(scope, kind, query);
        if (count(kind, selection) > maxRows) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
            "Narrow the filters and try the export again");
        jdbc.query(connection -> {
            PreparedStatement statement = connection.prepareStatement(selection.exportQuery(kind));
            statement.setFetchSize(500);
            for (int i = 0; i < selection.parameters().size(); i++) statement.setObject(i + 1, selection.parameters().get(i));
            return statement;
        }, (RowCallbackHandler) rs -> row.accept(TransportStore.readRow(rs)));
    }

    private long count(Kind kind, Selection selection) {
        Long result = jdbc.queryForObject(selection.countQuery(kind), Long.class, selection.parameters().toArray());
        return result == null ? 0 : result;
    }

    private Selection selection(TransportScope scope, Kind kind, Query query) {
        String alias = kind.alias;
        String scoped = " WHERE " + alias + ".tenant_id=? AND " + alias + ".branch_id=?";
        String board = switch (kind) {
            case ORDERS -> Boolean.TRUE.equals(query.unplanned()) || Boolean.TRUE.equals(query.eligibleOnly())
                ? " AND " + ORDERS_UNPLANNED : "";
            case LOADS -> Boolean.TRUE.equals(query.availableOnly()) ? " AND " + LOADS_AVAILABLE : "";
            case TRIPS -> Boolean.TRUE.equals(query.activeOnly()) ? " AND " + TRIP_ACTIVE : "";
            case TRACKING -> "";
        };
        List<Object> parameters = new ArrayList<>(List.of(scope.tenantId(), scope.branchId()));
        StringBuilder where = new StringBuilder(scoped).append(board);
        if (query.loadId() != null) {
            if (kind != Kind.ORDERS) throw invalid("A load filter can only be used with orders");
            where.append(" AND o.load_id=?");
            parameters.add(query.loadId());
        }
        String statusPredicates = kind == Kind.TRIPS ? scoped : where.toString();
        List<Object> statusParameters = List.copyOf(parameters);
        String status = clean(query.status());
        if (!status.isEmpty()) {
            status = status.toUpperCase(Locale.ROOT);
            if (!kind.statuses.contains(status)) throw invalid("Choose a valid register status");
            where.append(" AND ").append(alias).append(".status=?");
            parameters.add(status);
        }
        String search = clean(query.search());
        String searchColumn = clean(query.searchColumn());
        Column column = searchColumn.isEmpty() ? null : kind.column(searchColumn);
        if (!search.isEmpty()) {
            String pattern = "%" + GridRules.likeLiteral(GridRules.fold(search)) + "%";
            if (column != null) where.append(" AND ").append(like(column.expression(), parameters, pattern));
            else appendSearch(kind, where, parameters, pattern);
        }
        List<GridRules.Rule> filters = GridRules.parse(query.filters());
        if (!filters.isEmpty()) {
            features.requireEnabled(scope.tenantId(), TenantFeatureFlags.Feature.GRID_FILTERS);
            for (var rule : filters) appendRule(kind.column(rule.column()), rule, where, parameters);
        }
        String sort = clean(query.sort());
        String direction = clean(query.direction()).toLowerCase(Locale.ROOT);
        if (!direction.isEmpty() && !"asc".equals(direction) && !"desc".equals(direction)) throw invalid("Choose a valid sort direction");
        String sqlDirection = "asc".equals(direction) ? " ASC" : " DESC";
        Column sortColumn = kind.column(sort.isEmpty() ? "createdAt" : sort);
        String directed = sqlDirection + (" ASC".equals(sqlDirection) || kind == Kind.TRACKING && !sort.isEmpty() ? " NULLS LAST" : "");
        String order = " ORDER BY " + sortColumn.expression() + directed
            + (sortColumn.expression().equals(alias + ".reference") ? "" : "," + alias + ".reference" + sqlDirection);
        boolean joinedSort = switch (kind) {
            case ORDERS -> "customerName".equals(sort);
            case TRACKING -> Set.of("customerName", "tripReference", "vehicleName", "latestEta").contains(sort);
            case LOADS -> "vehicleName".equals(sort);
            case TRIPS -> "vehicleName".equals(sort) || "driverName".equals(sort);
        };
        return new Selection(where.toString(), parameters, order, !search.isEmpty() || !filters.isEmpty(), sortColumn.expression(),
            directed, joinedSort, statusPredicates, statusParameters);
    }

    private static void appendSearch(Kind kind, StringBuilder where, List<Object> parameters, String pattern) {
        var terms = new ArrayList<String>();
        for (String expression : kind.searchFields) terms.add(like(expression, parameters, pattern));
        if (kind == Kind.TRIPS) {
            terms.add("EXISTS (SELECT 1 " + TRIP_STOPS + " AND " + like("s.location", parameters, pattern) + ")");
            terms.add("EXISTS (SELECT 1 FROM transport_trip_orders j JOIN transport_orders o"
                + " ON (o.tenant_id,o.branch_id,o.id)=(j.tenant_id,j.branch_id,j.order_id) " + CUSTOMER_JOIN
                + " WHERE (j.tenant_id,j.branch_id,j.trip_id)=(t.tenant_id,t.branch_id,t.id) AND ("
                + like("o.reference", parameters, pattern) + " OR " + like("c.name", parameters, pattern) + "))");
        }
        where.append(" AND (").append(String.join(" OR ", terms)).append(")");
    }

    private static String resourceJoin(String resource, String entity, String foreignKey) {
        return " LEFT JOIN transport_resources " + resource + " ON (" + resource + ".tenant_id," + resource + ".branch_id,"
            + resource + ".id)=(" + entity + ".tenant_id," + entity + ".branch_id," + entity + "." + foreignKey + ")\n";
    }

    private static String activeLoadTrip(String load) {
        return "(SELECT assigned.id FROM transport_trips assigned WHERE (assigned.tenant_id,assigned.branch_id,assigned.load_id)="
            + "(" + load + ".tenant_id," + load + ".branch_id," + load + ".id) AND assigned.status<>'CANCELLED')";
    }

}
