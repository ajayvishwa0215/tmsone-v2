package com.tmsone.platform.transport;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
class TransportStore {
    private static final String ORDER_COLUMNS = """
        o.*, c.name AS customer_name, l.reference AS load_reference,
               t.reference AS trip_reference, t.latest_eta, (v.code || ' · ' || v.name) AS vehicle_name
        """;
    private static final String ORDER_JOINS = """
        FROM transport_orders o
        JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id) = (o.tenant_id,o.branch_id,o.customer_id)
        LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id) = (o.tenant_id,o.branch_id,o.trip_id)
        LEFT JOIN transport_loads l ON (l.tenant_id,l.branch_id,l.id) = (o.tenant_id,o.branch_id,o.load_id)
        LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id) = (t.tenant_id,t.branch_id,t.vehicle_id)
        """;
    static final String ORDER_SELECT = "SELECT " + ORDER_COLUMNS + ORDER_JOINS + """
        WHERE o.tenant_id=? AND o.branch_id=?
        """;
    private static final String TRIP_SELECT = """
        SELECT t.*, (v.code || ' · ' || v.name) AS vehicle_name,
               (tr.code || ' · ' || tr.name) AS trailer_name, d.name AS driver_name, h.name AS helper_name,
               a.id AS carrier_award_id,c.name AS awarded_carrier_name,n.reference AS carrier_tender_reference,
               EXISTS (SELECT 1 FROM transport_carrier_recoveries q
                       WHERE (q.tenant_id,q.branch_id,q.trip_id)=(t.tenant_id,t.branch_id,t.id)) AS has_carrier_recovery,
               (t.estimated_fuel + t.estimated_driver_pay + t.estimated_tolls + t.estimated_other) AS cost_total,
               (coalesce(t.rate,0) - t.estimated_fuel - t.estimated_driver_pay - t.estimated_tolls - t.estimated_other) AS estimated_margin
        FROM transport_trips t
        LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id) = (t.tenant_id,t.branch_id,t.vehicle_id)
        LEFT JOIN transport_resources tr ON (tr.tenant_id,tr.branch_id,tr.id) = (t.tenant_id,t.branch_id,t.trailer_id)
        LEFT JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id) = (t.tenant_id,t.branch_id,t.driver_id)
        LEFT JOIN transport_resources h ON (h.tenant_id,h.branch_id,h.id) = (t.tenant_id,t.branch_id,t.helper_id)
        LEFT JOIN digital_carrier_awards a ON (a.tenant_id,a.branch_id,a.trip_id)=(t.tenant_id,t.branch_id,t.id) AND a.status='AWARDED'
        LEFT JOIN digital_carrier_tenders n ON (n.tenant_id,n.branch_id,n.id)=(a.tenant_id,a.branch_id,a.tender_id)
        LEFT JOIN digital_carriers c ON (c.tenant_id,c.branch_id,c.id)=(a.tenant_id,a.branch_id,a.carrier_id)
        WHERE t.tenant_id=? AND t.branch_id=?
        """;
    private static final String LOAD_SELECT = """
        SELECT l.*, (v.code || ' · ' || v.name) AS vehicle_name, t.id AS trip_id,
               ARRAY(SELECT x.order_id FROM transport_load_orders x
                     WHERE (x.tenant_id,x.branch_id,x.load_id) = (l.tenant_id,l.branch_id,l.id)
                     ORDER BY x.order_id) AS order_ids
        FROM transport_loads l
        LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id) = (l.tenant_id,l.branch_id,l.vehicle_id)
        LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.load_id) = (l.tenant_id,l.branch_id,l.id)
             AND t.status <> 'CANCELLED'
        WHERE l.tenant_id=? AND l.branch_id=?
        """;
    private final JdbcTemplate jdbc;

    TransportStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Map<String, Object>> orders(TransportScope scope) {
        return rows(scope, ORDER_SELECT + " ORDER BY o.created_at DESC,o.reference DESC");
    }

    Map<String, Object> order(TransportScope scope, UUID id) {
        return require(scope, ORDER_SELECT + " AND o.id=?", "Order", id);
    }

    List<Map<String, Object>> loads(TransportScope scope) {
        return rows(scope, LOAD_SELECT + " ORDER BY l.created_at DESC,l.reference DESC");
    }

    Map<String, Object> load(TransportScope scope, UUID id) {
        return require(scope, LOAD_SELECT + " AND l.id=?", "Load", id);
    }

    List<Map<String, Object>> trips(TransportScope scope) {
        List<Map<String, Object>> trips = rows(scope, TRIP_SELECT + " ORDER BY t.created_at DESC,t.reference DESC");
        if (trips.isEmpty()) return trips;
        var orders = byTrip(scope, "SELECT x.trip_id AS group_trip_id," + ORDER_COLUMNS + ORDER_JOINS + """
            JOIN transport_trip_orders x ON (x.tenant_id,x.branch_id,x.order_id)=(o.tenant_id,o.branch_id,o.id)
            WHERE o.tenant_id=? AND o.branch_id=?
            ORDER BY x.trip_id,o.pickup_at,o.reference
            """);
        var stops = byTrip(scope, STOP_READ + " ORDER BY trip_id,sequence");
        var routes = byTrip(scope, ROUTE_READ);
        var events = byTrip(scope, EVENT_READ + " ORDER BY trip_id,occurred_at,created_at,id");
        var documents = byTrip(scope, DOCUMENT_READ + " ORDER BY trip_id,created_at,id");
        var assignments = byTrip(scope, ASSIGNMENT_READ + " ORDER BY a.trip_id,a.created_at DESC,a.id");
        var lanes = byTrip(scope, PRIMARY_LANE_READ);
        lanes.putAll(byTrip(scope, INCOMING_LANE_READ));
        for (var trip : trips) {
            UUID id = uuid(trip,"id");
            var linked = orders.getOrDefault(id,List.of());
            trip.put("orderIds",linked.stream().map(order -> uuid(order,"id")).toList());
            trip.put("orders",linked);
            trip.put("incomingHandoff",firstRow(lanes,id));
            trip.put("stops",stops.getOrDefault(id,List.of()));
            trip.put("route",firstRow(routes,id));
            trip.put("events",events.getOrDefault(id,List.of()));
            trip.put("documents",documents.getOrDefault(id,List.of()));
            trip.put("assignmentHistory",assignments.getOrDefault(id,List.of()));
        }
        return trips;
    }

    private Map<UUID,List<Map<String,Object>>> byTrip(TransportScope scope,String sql) {
        var grouped = new HashMap<UUID,List<Map<String,Object>>>();
        for (var row : rows(scope,sql)) {
            UUID key = (UUID) row.remove("groupTripId");
            grouped.computeIfAbsent(key,ignored -> new ArrayList<>()).add(row);
        }
        return grouped;
    }

    private static Map<String,Object> firstRow(Map<UUID,List<Map<String,Object>>> grouped,UUID id) {
        var matches = grouped.get(id);
        return matches==null ? null : matches.getFirst();
    }

    Map<String, Object> trip(TransportScope scope, UUID id) {
        return detail(scope, require(scope, TRIP_SELECT + " AND t.id=?", "Trip", id));
    }

    Map<String, Object> tripHeader(TransportScope scope, UUID id) {
        return require(scope, TRIP_SELECT + " AND t.id=?", "Trip", id);
    }

    List<Map<String, Object>> linkedOrders(TransportScope scope, UUID tripId) {
        return rows(scope, ORDER_SELECT + """
             AND EXISTS (
                SELECT 1 FROM transport_trip_orders x
                WHERE (x.tenant_id,x.branch_id,x.order_id) = (o.tenant_id,o.branch_id,o.id) AND x.trip_id=?
             )
             ORDER BY o.pickup_at,o.reference
            """, tripId);
    }

    List<Map<String, Object>> stops(TransportScope scope, UUID tripId) {
        return rows(scope, STOP_READ + " AND trip_id=? ORDER BY sequence",tripId).stream().map(TransportStore::removeGroup).toList();
    }

    Map<String, Object> pod(TransportScope scope, UUID tripId, UUID orderId) {
        return first(scope, """
            SELECT id, receiver, delivered_at, condition, signature, notes, delivered_quantity, reference, file_name, content_type,
                   reason_code_id,reason_snapshot
            FROM transport_pods WHERE tenant_id=? AND branch_id=? AND trip_id=? AND order_id=?
            """, tripId, orderId);
    }

    Map<String, Object> deliveryProgress(TransportScope scope, UUID orderId) {
        return require(scope, """
            SELECT coalesce(sum(p.delivered_quantity),0) AS partial_quantity,
                   max(p.delivered_at) AS last_partial_at
            FROM transport_partial_deliveries p WHERE p.tenant_id=? AND p.branch_id=? AND p.order_id=?
            """, "Delivery progress", orderId);
    }

    List<Map<String, Object>> partialDeliveries(TransportScope scope, UUID orderId) {
        return rows(scope, """
            SELECT p.id,p.trip_id,t.reference AS trip_reference,p.receiver,p.delivered_at,
                   p.signature,p.notes,p.delivered_quantity,p.reference,p.file_name,p.reason_code_id,p.reason_snapshot
            FROM transport_partial_deliveries p
            JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(p.tenant_id,p.branch_id,p.trip_id)
            WHERE p.tenant_id=? AND p.branch_id=? AND p.order_id=?
            ORDER BY p.delivered_at,p.created_at,p.id
            """, orderId);
    }

    List<Map<String, Object>> orderHandoffs(TransportScope scope, UUID orderId) {
        return rows(scope, """
            SELECT h.id,h.sequence,h.kind,h.quantity,h.pickup_location,h.delivery_location,h.reason,h.created_at,
                   h.source_trip_id,s.reference AS source_trip_reference,h.target_trip_id,t.reference AS target_trip_reference
            FROM transport_order_handoffs h
            JOIN transport_trips s ON (s.tenant_id,s.branch_id,s.id)=(h.tenant_id,h.branch_id,h.source_trip_id)
            JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(h.tenant_id,h.branch_id,h.target_trip_id)
            WHERE h.tenant_id=? AND h.branch_id=? AND h.order_id=?
            ORDER BY h.sequence
            """, orderId);
    }

    Map<String, Object> incomingHandoff(TransportScope scope, UUID tripId) {
        return removeGroup(first(scope,INCOMING_LANE_READ + " AND target_trip_id=?",tripId));
    }

    Map<String, Object> executionLane(TransportScope scope, UUID tripId) {
        var incoming = incomingHandoff(scope, tripId);
        if (incoming != null) return incoming;
        return removeGroup(first(scope,PRIMARY_LANE_READ + " AND l.trip_id=?",tripId));
    }

    private Map<String, Object> detail(TransportScope scope, Map<String, Object> header) {
        UUID id = uuid(header, "id");
        List<Map<String, Object>> orders = linkedOrders(scope, id);
        header.put("orderIds", orders.stream().map(row -> uuid(row, "id")).toList());
        header.put("orders", orders);
        header.put("incomingHandoff", executionLane(scope, id));
        header.put("stops", stops(scope, id));
        header.put("route", removeGroup(first(scope,ROUTE_READ + " AND trip_id=?",id)));
        header.put("events", tripRows(scope,EVENT_READ + " AND trip_id=? ORDER BY occurred_at,created_at,id",id));
        header.put("documents", tripRows(scope,DOCUMENT_READ + " AND trip_id=? ORDER BY created_at,id",id));
        header.put("assignmentHistory", tripRows(scope,ASSIGNMENT_READ + " AND a.trip_id=? ORDER BY a.created_at DESC,a.id",id));
        return header;
    }

    private List<Map<String,Object>> tripRows(TransportScope scope,String sql,UUID tripId) {
        return rows(scope,sql,tripId).stream().map(TransportStore::removeGroup).toList();
    }

    private static Map<String,Object> removeGroup(Map<String,Object> row) {
        if (row!=null) row.remove("groupTripId");
        return row;
    }

    private static final String STOP_READ = """
        SELECT trip_id AS group_trip_id,id,sequence,type,location,appointment_at,dwell_minutes,load_action,quantity,
               location_id,location_snapshot,
            contact,instructions,arrived_at,completed_at,status
        FROM transport_stops WHERE tenant_id=? AND branch_id=?
        """;
    private static final String ROUTE_READ = """
        SELECT trip_id AS group_trip_id,route_name,distance_km,duration_minutes,tolls,fuel,empty_km,objective
        FROM transport_routes WHERE tenant_id=? AND branch_id=?
        """;
    private static final String EVENT_READ = """
        SELECT trip_id AS group_trip_id,id,stop_id,event_type,note,occurred_at,eta,reason_code_id,reason_snapshot
        FROM transport_events WHERE tenant_id=? AND branch_id=?
        """;
    private static final String DOCUMENT_READ = """
        SELECT trip_id AS group_trip_id,id,kind,file_name,content_type,created_at
        FROM transport_documents WHERE tenant_id=? AND branch_id=?
        """;
    private static final String INCOMING_LANE_READ = """
        SELECT target_trip_id AS group_trip_id,order_id,quantity,pickup_location,delivery_location,kind
        FROM transport_order_handoffs WHERE tenant_id=? AND branch_id=?
        """;
    private static final String PRIMARY_LANE_READ = """
        SELECT l.trip_id AS group_trip_id,l.order_id,o.quantity,l.pickup_location,l.delivery_location,'PRIMARY' AS kind,l.reason
        FROM transport_consignment_legs l
        JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.id)=(l.tenant_id,l.branch_id,l.order_id)
        WHERE l.tenant_id=? AND l.branch_id=?
        """;
    private static final String ASSIGNMENT_READ = """
            SELECT a.trip_id AS group_trip_id,a.id,a.created_at,a.reason,old_v.code AS previous_vehicle,new_v.code AS vehicle,
                   old_d.name AS previous_driver,new_d.name AS driver
            FROM transport_assignment_changes a
            JOIN transport_resources old_v ON (old_v.tenant_id,old_v.branch_id,old_v.id)=(a.tenant_id,a.branch_id,a.old_vehicle_id)
            JOIN transport_resources new_v ON (new_v.tenant_id,new_v.branch_id,new_v.id)=(a.tenant_id,a.branch_id,a.new_vehicle_id)
            JOIN transport_resources old_d ON (old_d.tenant_id,old_d.branch_id,old_d.id)=(a.tenant_id,a.branch_id,a.old_driver_id)
            JOIN transport_resources new_d ON (new_d.tenant_id,new_d.branch_id,new_d.id)=(a.tenant_id,a.branch_id,a.new_driver_id)
            WHERE a.tenant_id=? AND a.branch_id=?
            """;

    void lockBranch(TransportScope scope) {
        require(scope, "SELECT id FROM branches WHERE tenant_id=? AND id=? AND active FOR UPDATE", "Branch");
    }

    LocalDateTime localNow(TransportScope scope) {
        String timezone = string(require(scope, "SELECT timezone FROM branches WHERE tenant_id=? AND id=?", "Branch"), "timezone");
        return LocalDateTime.now(ZoneId.of(timezone)).withNano(0);
    }

    void audit(TransportScope scope, String event, String entityType, UUID id) {
        jdbc.update("""
            INSERT INTO audit_events (tenant_id, actor_user_id, event_key, entity_type, entity_id, detail)
            VALUES (?,?,?,?,?, jsonb_build_object('branchId', CAST(? AS uuid)))
            """, scope.tenantId(), scope.userId(), "transport." + event, entityType, id.toString(), scope.branchId());
    }

    void event(TransportScope scope, UUID tripId, UUID stopId, String type, String note, LocalDateTime at, LocalDateTime eta) {
        event(scope,tripId,stopId,type,note,at,eta,null);
    }

    void event(TransportScope scope,UUID tripId,UUID stopId,String type,String note,LocalDateTime at,LocalDateTime eta,
               com.tmsone.platform.master.MasterCatalog.Entry reason) {
        jdbc.update("""
            INSERT INTO transport_events (tenant_id,branch_id,trip_id,stop_id,event_type,note,occurred_at,eta,reason_code_id,reason_snapshot)
            VALUES (?,?,?,?,?,?,?,?,?,cast(? AS jsonb))
            """, scope.tenantId(), scope.branchId(), tripId, stopId, type, note, at, eta,reason==null?null:reason.id(),
            TransportMasterDefaults.snapshot(reason));
    }

    Map<String, Object> require(TransportScope scope, String sql, String name, Object... trailing) {
        Map<String, Object> row = first(scope, sql, trailing);
        if (row == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, name + " was not found in this branch");
        }
        return row;
    }

    Map<String, Object> first(TransportScope scope, String sql, Object... trailing) {
        return rows(scope, sql, trailing).stream().findFirst().orElse(null);
    }

    List<Map<String, Object>> rows(TransportScope scope, String sql, Object... trailing) {
        List<Object> parameters = new ArrayList<>();
        parameters.add(scope.tenantId());
        parameters.add(scope.branchId());
        parameters.addAll(Arrays.asList(trailing));
        return jdbc.query(sql, (rs, row) -> readRow(rs), parameters.toArray());
    }

    static Map<String, Object> readRow(ResultSet rs) throws SQLException {
        Map<String, Object> values = new LinkedHashMap<>();
        var columns = rs.getMetaData();
        for (int i = 1; i <= columns.getColumnCount(); i++) {
            String name = columns.getColumnLabel(i);
            if ("tenant_id".equals(name) || "branch_id".equals(name)) {
                continue;
            }
            Object value = switch (columns.getColumnTypeName(i)) {
                case "timestamptz" -> rs.getObject(i, OffsetDateTime.class);
                case "jsonb" -> TransportMasterDefaults.json(rs.getString(i));
                default -> typedColumn(rs.getObject(i));
            };
            values.put(camelCase(name), value);
        }
        return values;
    }

    static String string(Map<String, Object> record, String key) {
        return Objects.toString(record.get(key), null);
    }

    static UUID uuid(Map<String, Object> record, String key) {
        return (UUID) record.get(key);
    }

    static BigDecimal amount(Map<String, Object> record, String key) {
        Number value = (Number) record.get(key);
        return value == null ? BigDecimal.ZERO : new BigDecimal(value.toString());
    }

    static LocalDateTime timestamp(Map<String, Object> record, String key) {
        return (LocalDateTime) record.get(key);
    }

    private static Object typedColumn(Object value) throws SQLException {
        return switch (value) {
            case Timestamp timestamp -> timestamp.toLocalDateTime();
            case java.sql.Date date -> date.toLocalDate();
            case java.sql.Array array -> {
                try {
                    yield List.of((Object[]) array.getArray());
                } finally {
                    array.free();
                }
            }
            case null, default -> value;
        };
    }

    private static String camelCase(String name) {
        StringBuilder result = new StringBuilder(name.length());
        boolean uppercase = false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '_') {
                uppercase = true;
            } else {
                result.append(uppercase ? Character.toUpperCase(c) : c);
                uppercase = false;
            }
        }
        return result.toString();
    }
}
