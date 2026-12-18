package com.tmsone.platform.digital;

import com.tmsone.platform.digital.DigitalAccess.Scope;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
class DigitalDriverStore {
    static final Set<String> ACTIVE = Set.of("DISPATCHED","IN_TRANSIT","DELAYED");
    static final Set<String> READY_CHECK = Set.of("PLANNED","DISPATCHED");
    private static final String TRIPS = """
        SELECT t.id,t.reference,t.status,t.cargo_description,t.quantity,t.unit,t.weight_tonnes,t.equipment,
               t.planned_dispatch_at,t.latest_eta,t.purpose,v.code AS vehicle_code,v.name AS vehicle_name,
               t.vehicle_id,t.driver_id,d.name AS driver_name,t.helper_id,h.name AS helper_name
        FROM transport_trips t
        LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
        LEFT JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id)=(t.tenant_id,t.branch_id,t.driver_id)
        LEFT JOIN transport_resources h ON (h.tenant_id,h.branch_id,h.id)=(t.tenant_id,t.branch_id,t.helper_id)
        WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.driver_id IS NOT NULL
          AND t.status IN ('PLANNED','DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED','CLOSED')
        """;
    private static final String DOC_KINDS = """
        AND kind IN ('TRIP_SHEET','DRIVER_INSTRUCTIONS','LOAD_DOCUMENT','GATE_PASS')
        """;
    private final NamedParameterJdbcTemplate jdbc;

    DigitalDriverStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Map<String,Object> workspace(Scope scope) {
        String filter = scope.internal() ? "" : " AND :driver IN (t.driver_id,t.helper_id)";
        return Map.of("businessDate", now(scope).toLocalDate(), "timezone", zone(scope).getId(), "currency", scope.currency(),
            "trips", list(scope, TRIPS + filter + """
                ORDER BY CASE t.status WHEN 'DISPATCHED' THEN 0 WHEN 'IN_TRANSIT' THEN 1 WHEN 'DELAYED' THEN 2
                    WHEN 'PLANNED' THEN 3 WHEN 'DELIVERED' THEN 4 ELSE 5 END,
                    t.planned_dispatch_at DESC NULLS LAST,t.created_at DESC,t.id
                LIMIT 300
                """,  null, "driver", scope.subjectId()));
    }


    Map<String,Object> trip(Scope scope, UUID tripId) {
        String filter = scope.internal() ? "" : " AND :driver IN (t.driver_id,t.helper_id)";
        return one(scope, TRIPS + " AND t.id=:trip" + filter, "Assigned trip", tripId, "driver", scope.subjectId());
    }

    Map<String,Object> detail(Scope scope, UUID tripId) {
        Map<String,Object> result = trip(scope,tripId);
        result.put("notes", one(scope, """
            SELECT notes FROM transport_trips WHERE tenant_id=:tenant AND branch_id=:branch AND id=:trip
            """, "Trip instructions",tripId).get("notes"));
        result.put("assignmentChangedAt", one(scope, """
            SELECT max(created_at) AT TIME ZONE :zone AS changed_at FROM transport_assignment_changes
            WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip
            """, "Assignment history",tripId).get("changedAt"));
        result.put("attendance",attendance(scope,tripId,scope.internal() ? (UUID)result.get("driverId") : scope.subjectId()));
        result.put("route", first(scope, """
            SELECT route_name,distance_km,duration_minutes,empty_km
            FROM transport_routes WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip
            """, tripId));
        result.put("stops", list(scope, """
            SELECT s.id,s.sequence,s.type,s.location,s.appointment_at,s.dwell_minutes,s.load_action,s.quantity,s.contact,
                s.instructions,s.arrived_at,s.completed_at,s.status,q.loaded_quantity
            FROM transport_stops s
            LEFT JOIN digital_driver_pickup_quantities q
                ON (q.tenant_id,q.branch_id,q.trip_id,q.stop_id)=(s.tenant_id,s.branch_id,s.trip_id,s.id)
            WHERE s.tenant_id=:tenant AND s.branch_id=:branch AND s.trip_id=:trip ORDER BY s.sequence
            """, tripId));
        result.put("orders", list(scope, """
            SELECT o.id,o.reference,o.customer_reference,c.name AS customer_name,
                coalesce(h.pickup_location,l.pickup_location,o.pickup_location) AS pickup_location,
                coalesce(h.delivery_location,l.delivery_location,o.delivery_location) AS delivery_location,
                o.pickup_contact,o.delivery_contact,o.pickup_at,o.delivery_at,o.cargo_description,
                o.quantity,o.unit,o.weight_tonnes,o.status,o.instructions,
                o.trip_id=x.trip_id AS current_assignment,
                (l.trip_id IS NOT NULL OR coalesce(h.kind='SECONDARY',false)) AS intermediate_leg,
                coalesce(a.confirmed,0) AS partial_quantity,o.quantity-coalesce(a.confirmed,0) AS remaining_quantity,
                p.id AS pod_id,p.receiver,p.delivered_at,p.condition,p.signature,p.reference AS proof_reference,
                p.delivered_quantity,p.notes AS proof_notes,p.file_name AS proof_file_name
            FROM transport_trip_orders x
            JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.id)=(x.tenant_id,x.branch_id,x.order_id)
            JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.customer_id)
            LEFT JOIN transport_order_handoffs h
                ON (h.tenant_id,h.branch_id,h.target_trip_id,h.order_id)=(x.tenant_id,x.branch_id,x.trip_id,x.order_id)
            LEFT JOIN transport_consignment_legs l
                ON (l.tenant_id,l.branch_id,l.trip_id,l.order_id)=(x.tenant_id,x.branch_id,x.trip_id,x.order_id)
            LEFT JOIN LATERAL (
                SELECT sum(a.delivered_quantity) AS confirmed FROM transport_partial_deliveries a
                WHERE (a.tenant_id,a.branch_id,a.order_id)=(x.tenant_id,x.branch_id,x.order_id)
                  AND (o.trip_id=x.trip_id OR a.trip_id=x.trip_id)
            ) a ON true
            LEFT JOIN transport_pods p ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(x.tenant_id,x.branch_id,x.trip_id,x.order_id)
            WHERE x.tenant_id=:tenant AND x.branch_id=:branch AND x.trip_id=:trip ORDER BY o.pickup_at,o.reference
            """, tripId));
        result.put("timeline",list(scope, """
            SELECT e.id,e.stop_id,e.event_type,e.note,e.occurred_at,e.eta,d.name AS driver_name
            FROM transport_events e LEFT JOIN transport_resources d
                ON (d.tenant_id,d.branch_id,d.id)=(e.tenant_id,e.branch_id,e.driver_id)
            WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.trip_id=:trip
              AND e.event_type IN ('PLANNED','DISPATCHED','DEPARTED','DRIVER_CHECK_IN','DRIVER_CHECK_OUT','STOP_ARRIVED','STOP_COMPLETED',
                'DELAY','ETA','RESUME','POD_RECORDED','PARTIAL_DELIVERY_RECORDED','ASSIGNMENT_CHANGED','CARRIER_RECOVERY_APPROVED',
                'CARGO_HANDED_OFF','CARGO_HANDOFF_PLANNED','DELIVERED','CLOSED','NOTE')
            ORDER BY e.occurred_at DESC,e.created_at DESC,e.id DESC LIMIT 100
            """,tripId));
        result.put("documents",list(scope, """
            SELECT id,kind,file_name,created_at AT TIME ZONE :zone AS created_at
            FROM transport_documents WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip
            """ + DOC_KINDS + " ORDER BY created_at DESC,id",tripId));
        result.put("acknowledgements",list(scope, """
            SELECT a.id,a.driver_id,r.name AS driver_name,a.note,a.acknowledged_at AT TIME ZONE :zone AS acknowledged_at
            FROM digital_driver_acknowledgements a JOIN transport_resources r
                ON (r.tenant_id,r.branch_id,r.id)=(a.tenant_id,a.branch_id,a.driver_id)
            WHERE a.tenant_id=:tenant AND a.branch_id=:branch AND a.trip_id=:trip ORDER BY a.acknowledged_at DESC
            """,tripId));
        result.put("inspections",list(scope, """
            SELECT i.id,i.driver_id,r.name AS driver_name,i.tyres_ok,i.brakes_ok,i.lights_ok,i.paperwork_ok,i.load_secure,
                i.passed,i.note,i.recorded_at AT TIME ZONE :zone AS recorded_at
            FROM digital_driver_inspections i JOIN transport_resources r
                ON (r.tenant_id,r.branch_id,r.id)=(i.tenant_id,i.branch_id,i.driver_id)
            WHERE i.tenant_id=:tenant AND i.branch_id=:branch AND i.trip_id=:trip
            ORDER BY i.recorded_at DESC,i.id DESC LIMIT 200
            """,tripId));
        result.put("messages",list(scope, """
            SELECT m.id,m.sender_kind,u.display_name AS sender_name,m.message,m.sent_at AT TIME ZONE :zone AS sent_at
            FROM digital_driver_messages m JOIN app_users u ON u.id=m.actor_id
            WHERE m.tenant_id=:tenant AND m.branch_id=:branch AND m.trip_id=:trip ORDER BY m.sent_at DESC,m.id DESC LIMIT 200
            """,tripId));
        result.put("incidents",list(scope, """
            SELECT id,driver_id,incident_type,severity,location,details,occurred_at,status,resolution_note,
                resolved_at AT TIME ZONE :zone AS resolved_at
            FROM digital_driver_incidents WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip
            ORDER BY CASE status WHEN 'OPEN' THEN 0 ELSE 1 END,occurred_at DESC,id DESC LIMIT 200
            """,tripId));
        String filter = scope.internal() ? "" : " AND e.driver_id=:driver";
        result.put("expenses",list(scope, """
            SELECT e.id,e.driver_id,r.name AS driver_name,e.category,e.incurred_on,e.amount,e.reference,e.notes,e.file_name,
                e.status,e.review_note,e.cost_id,e.fuel_fill_id,e.submitted_at AT TIME ZONE :zone AS submitted_at,
                e.reviewed_at AT TIME ZONE :zone AS reviewed_at
            FROM digital_driver_expenses e JOIN transport_resources r
                ON (r.tenant_id,r.branch_id,r.id)=(e.tenant_id,e.branch_id,e.driver_id)
            WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.trip_id=:trip
            """ + filter + " ORDER BY e.submitted_at DESC,e.id DESC LIMIT 200",tripId, "driver",scope.subjectId()));
        result.put("closure",first(scope, """
            SELECT id,driver_id,status,request_note,requested_at AT TIME ZONE :zone AS requested_at,
                review_note,reviewed_at AT TIME ZONE :zone AS reviewed_at
            FROM digital_driver_closures WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip
            """,tripId));
        return result;
    }

    void requireDocument(Scope scope, UUID tripId, UUID documentId) {
        one(scope, """
            SELECT id FROM transport_documents WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip AND id=:id
            """ + DOC_KINDS,"Driver document",tripId,"id",documentId);
    }

    void lock(Scope scope) {
        one(scope,"SELECT id FROM branches WHERE tenant_id=:tenant AND id=:branch AND active FOR UPDATE","Branch",null);
    }

    Map<String,Object> attendance(Scope scope,UUID tripId,UUID driverId) {
        return first(scope,"""
            SELECT max(occurred_at) FILTER (WHERE event_type='DRIVER_CHECK_IN') AS checked_in_at,
                   max(occurred_at) FILTER (WHERE event_type='DRIVER_CHECK_OUT') AS checked_out_at
            FROM transport_events e
            WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.trip_id=:trip AND e.driver_id=:driver
              AND e.event_type IN ('DRIVER_CHECK_IN','DRIVER_CHECK_OUT')
              AND e.created_at >= coalesce((
                  SELECT max(c.created_at) FROM transport_assignment_changes c
                  WHERE c.tenant_id=:tenant AND c.branch_id=:branch AND c.trip_id=:trip
                    AND c.old_driver_id<>c.new_driver_id AND c.new_driver_id=:driver
              ),'-infinity'::timestamptz)
            """,tripId,"driver",driverId);
    }

    UUID driver(Scope scope, Map<String,Object> trip, UUID requested) {
        UUID id = scope.internal() ? requested == null ? (UUID)trip.get("driverId") : requested : scope.subjectId();
        if (id == null || !(id.equals(trip.get("driverId")) || id.equals(trip.get("helperId")))) {
            throw missing("Assigned driver");
        }
        if (requested != null && !id.equals(requested)) throw missing("Assigned driver");
        return id;
    }

    Map<String,Object> one(Scope scope,String sql,String label,UUID trip,Object... values) {
        Map<String,Object> row = first(scope,sql,trip,values);
        if (row==null) throw missing(label);
        return row;
    }

    Map<String,Object> first(Scope scope,String sql,UUID trip,Object... values) {
        return list(scope,sql,trip,values).stream().findFirst().orElse(null);
    }

    List<Map<String,Object>> list(Scope scope,String sql,UUID trip,Object... values) {
        return jdbc.queryForList(sql,parameters(scope,trip,values)).stream().map(DigitalDriverStore::camelRow).toList();
    }

    int update(Scope scope,String sql,UUID trip,Object... values) {
        return jdbc.update(sql,parameters(scope,trip,values));
    }

    UUID id(Scope scope,String sql,UUID trip,Object... values) {
        List<UUID> ids=jdbc.queryForList(sql,parameters(scope,trip,values),UUID.class);
        return ids.isEmpty() ? null : ids.getFirst();
    }

    private static MapSqlParameterSource parameters(Scope scope,UUID trip,Object... values) {
        var args=new MapSqlParameterSource("tenant",scope.tenant()).addValue("branch",scope.branch())
            .addValue("actor",scope.actor()).addValue("trip",trip).addValue("zone",zone(scope).getId());
        for (int i=0;i<values.length;i+=2) args.addValue((String)values[i],values[i+1]);
        return args;
    }

    static ZoneId zone(Scope scope) {
        return scope.timezone();
    }

    static LocalDateTime now(Scope scope) {
        return LocalDateTime.now(zone(scope)).withNano(0);
    }

    static String text(String value) {
        return value==null || value.isBlank() ? null : value.strip();
    }

    static String required(String value,String label) {
        String clean=text(value);
        if (clean==null) throw invalid(label);
        return clean;
    }

    static ResponseStatusException invalid(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,detail);
    }

    static ResponseStatusException missing(String label) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND,label+" was not found in this workspace");
    }

    static ResponseStatusException conflict(String detail) {
        return new ResponseStatusException(HttpStatus.CONFLICT,detail);
    }

    private static Map<String,Object> camelRow(Map<String,Object> row) {
        Map<String,Object> result=new LinkedHashMap<>();
        row.forEach((key,value)-> {
            String[] parts=key.split("_");
            StringBuilder name=new StringBuilder(parts[0]);
            for (int i=1;i<parts.length;i++) name.append(Character.toUpperCase(parts[i].charAt(0))).append(parts[i].substring(1));
            Object normalized=switch (value) {
                case Timestamp stamp -> stamp.toLocalDateTime();
                case Date date -> date.toLocalDate();
                case null, default -> value;
            };
            result.put(name.toString(),normalized);
        });
        return result;
    }
}
