package com.tmsone.platform.control;

import static com.tmsone.platform.control.ControlTowerTypes.*;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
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
class ControlTowerQueries {
    private static final Duration STALE_GPS_POSITION = Duration.ofMinutes(5);
    private static final Duration VISIBLE_GPS_POSITION = Duration.ofHours(24);
    private static final Set<String> GPS_TRIP_STATUSES = Set.of("DISPATCHED","IN_TRANSIT","DELAYED");
    static final String MOVING = "('DISPATCHED','IN_TRANSIT','DELAYED')";
    static final String ACTIVE_WORK = "('OPEN','IN_PROGRESS','WAITING_PARTS')";
    static final String ORDER_QUEUE = """
        FROM transport_orders o
        LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(o.tenant_id,o.branch_id,o.trip_id)
        WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.status IN ('BOOKED','PLANNED')
        """;
    static final String UNASSIGNED = " AND (t.id IS NULL OR t.vehicle_id IS NULL OR t.driver_id IS NULL)";
    static final String MISSING_PROOF = """
        FROM transport_orders o LEFT JOIN transport_pods p
            ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(o.tenant_id,o.branch_id,o.trip_id,o.id)
        WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.status IN ('DELIVERED','CLOSED')
            AND NOT coalesce(p.signature IN ('RECEIVER_SIGNED','DIGITAL_CONFIRMATION') OR p.file_name IS NOT NULL,false)
        """;
    static final String TRIP_TIMING = """
        FROM transport_trips t
        LEFT JOIN LATERAL (
            SELECT max(o.delivery_at) AS promised
            FROM transport_trip_orders r JOIN transport_orders o
                ON (o.tenant_id,o.branch_id,o.id)=(r.tenant_id,r.branch_id,r.order_id)
            WHERE (r.tenant_id,r.branch_id,r.trip_id)=(t.tenant_id,t.branch_id,t.id)
        ) promise ON true
        LEFT JOIN LATERAL (
            SELECT appointment_at AS planned_delivery
            FROM transport_stops s WHERE (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id)
              AND s.type='DELIVERY' AND s.appointment_at IS NOT NULL ORDER BY s.sequence DESC LIMIT 1
        ) appointment ON true
        """;
    static final String DELAYED = """
        coalesce((t.status='DELAYED' OR coalesce(promise.promised,appointment.planned_delivery)<:now
            OR t.latest_eta>coalesce(promise.promised,appointment.planned_delivery)),false)
        """;
    static final String DELAY_MINUTES = """
        greatest(0, floor(extract(epoch FROM (greatest(:now,t.latest_eta)
            - coalesce(promise.promised,appointment.planned_delivery)))/60))::bigint
        """;
    static final String MOVING_ROWS = " WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.status IN " + MOVING;
    static final String LIVE_ORDER = "delayed DESC,latest_eta NULLS LAST,planned_dispatch_at,reference,id";
    static final String LIVE_KEYS = "SELECT t.id,t.reference,t.latest_eta,t.planned_dispatch_at," + DELAYED + " AS delayed "
        + TRIP_TIMING + MOVING_ROWS;
    static final String TRIP_SELECT = """
        SELECT t.id,t.reference,t.status,t.cargo_description,t.planned_dispatch_at,t.latest_eta,t.vehicle_id,t.driver_id,
            v.code AS vehicle_code,v.name AS vehicle_name,d.name AS driver_name,r.route_name,r.distance_km,
            coalesce(promise.promised,appointment.planned_delivery) AS promised_delivery,
            (t.status IN %s AND %s) AS delayed,
            ns.location AS next_stop,ns.type AS next_stop_type,ns.appointment_at AS next_appointment,
            ls.location AS last_stop,ls.milestone_at AS last_stop_at,counts.total_stops,counts.completed_stops,
            recent.occurred_at AS last_event_at,recent.event_type AS last_event
        """.formatted(MOVING,DELAYED) + TRIP_TIMING + """
        LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
        LEFT JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id)=(t.tenant_id,t.branch_id,t.driver_id)
        LEFT JOIN transport_routes r ON (r.tenant_id,r.branch_id,r.trip_id)=(t.tenant_id,t.branch_id,t.id)
        LEFT JOIN LATERAL (
            SELECT s.location,s.type,s.appointment_at FROM transport_stops s
            WHERE (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id) AND s.status<>'COMPLETED'
            ORDER BY sequence LIMIT 1
        ) ns ON true
        LEFT JOIN LATERAL (
            SELECT s.location,coalesce(s.completed_at,s.arrived_at) AS milestone_at
            FROM transport_stops s WHERE (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id)
              AND coalesce(s.completed_at,s.arrived_at) IS NOT NULL
            ORDER BY milestone_at DESC,s.sequence DESC LIMIT 1
        ) ls ON true
        CROSS JOIN LATERAL (
            SELECT count(*) AS total_stops,count(*) FILTER (WHERE status='COMPLETED') AS completed_stops
            FROM transport_stops s WHERE (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id)
        ) counts
        LEFT JOIN LATERAL (
            SELECT occurred_at,event_type FROM transport_events e
            WHERE (e.tenant_id,e.branch_id,e.trip_id)=(t.tenant_id,t.branch_id,t.id)
            ORDER BY occurred_at DESC,created_at DESC LIMIT 1
        ) recent ON true
        WHERE t.tenant_id=:tenant AND t.branch_id=:branch
        """;
    static final String VEHICLES = """
        SELECT v.id,v.code AS reference,v.name AS subject,v.equipment,v.capacity_tonnes,
            r.effective_availability AS status,r.readiness_reason,r.blocking_due_on
        FROM transport_resources v JOIN fleet_resource_readiness r
            ON (r.tenant_id,r.branch_id,r.resource_id)=(v.tenant_id,v.branch_id,v.id)
        WHERE v.tenant_id=:tenant AND v.branch_id=:branch AND v.kind='VEHICLE'
        """;
    private static final String INVOICE_PERIOD = """
        FROM commercial_invoices i
        WHERE i.tenant_id=:tenant AND i.branch_id=:branch AND i.status='ISSUED' AND i.currency=:currency
          AND i.issued_at >= cast(:today AS timestamp) AT TIME ZONE :timezone
          AND i.issued_at < (cast(:today AS date)+1)::timestamp AT TIME ZONE :timezone
        """;
    static final String FINISHED = """
        FROM transport_trips t
        JOIN (
            SELECT e.trip_id,max(e.occurred_at) AS delivered_at FROM transport_events e
            WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.event_type='DELIVERED'
              AND e.occurred_at>=cast(:from AS timestamp) AND e.occurred_at<(cast(:today AS date)+1)::timestamp
              AND NOT EXISTS (SELECT 1 FROM transport_events later
                  WHERE (later.tenant_id,later.branch_id,later.trip_id)=(e.tenant_id,e.branch_id,e.trip_id)
                    AND later.event_type='DELIVERED' AND later.occurred_at>=(cast(:today AS date)+1)::timestamp)
            GROUP BY e.trip_id
            UNION ALL
            SELECT p.trip_id,max(p.delivered_at) AS delivered_at FROM transport_pods p
            WHERE p.tenant_id=:tenant AND p.branch_id=:branch
              AND p.delivered_at>=cast(:from AS timestamp) AND p.delivered_at<(cast(:today AS date)+1)::timestamp
              AND NOT EXISTS (SELECT 1 FROM transport_events e
                  WHERE (e.tenant_id,e.branch_id,e.trip_id)=(p.tenant_id,p.branch_id,p.trip_id) AND e.event_type='DELIVERED')
              AND NOT EXISTS (SELECT 1 FROM transport_pods later
                  WHERE (later.tenant_id,later.branch_id,later.trip_id)=(p.tenant_id,p.branch_id,p.trip_id)
                    AND later.delivered_at>=(cast(:today AS date)+1)::timestamp)
            GROUP BY p.trip_id
        ) completed ON completed.trip_id=t.id
        WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.status IN ('DELIVERED','CLOSED')
        """;
    static final String PICKUPS = """
        FROM transport_orders o
        WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.status NOT IN ('CANCELLED','DRAFT')
          AND o.pickup_at>=cast(:from AS timestamp) AND o.pickup_at<(cast(:today AS date)+1)::timestamp
        """;
    static final String INVOICE_ROWS = """
        SELECT i.id,i.reference,i.status,i.document_type,i.net_amount,i.customer_name AS subject,
            i.issued_at AT TIME ZONE :timezone AS issued_at
        """+INVOICE_PERIOD;

    private final NamedParameterJdbcTemplate jdbc;

    ControlTowerQueries(NamedParameterJdbcTemplate jdbc) { this.jdbc=jdbc; }

    Metrics metrics(Scope scope,boolean revenueVisible) {
        Map<String,Object> totals=one(scope,"""
            SELECT (SELECT count(*) FROM transport_trips t %s) AS active_trips,
                (SELECT count(*) %s WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.status IN %s AND %s) AS delayed_trips,
                (SELECT count(*) %s) AS orders_to_dispatch,
                (SELECT count(*) %s %s) AS unassigned_orders,
                (SELECT count(*) FROM fleet_work_orders WHERE tenant_id=:tenant AND branch_id=:branch AND status IN %s) AS workshop_jobs,
                (SELECT count(*) %s) AS missing_pod,
                (SELECT count(*) FROM transport_resources x JOIN fleet_resource_readiness r
                    ON (r.tenant_id,r.branch_id,r.resource_id)=(x.tenant_id,x.branch_id,x.id)
                    WHERE x.tenant_id=:tenant AND x.branch_id=:branch AND x.kind='DRIVER'
                      AND r.effective_availability='AVAILABLE') AS ready_drivers
            """.formatted(MOVING_ROWS,TRIP_TIMING,MOVING,DELAYED,ORDER_QUEUE,ORDER_QUEUE,UNASSIGNED,ACTIVE_WORK,MISSING_PROOF));
        var revenue=revenueVisible ? jdbc.queryForObject("SELECT coalesce(sum(i.net_amount),0) "+INVOICE_PERIOD,
            scope.sql(),java.math.BigDecimal.class) : null;
        return new Metrics(number(totals,"activeTrips"),number(totals,"delayedTrips"),number(totals,"ordersToDispatch"),
            number(totals,"unassignedOrders"),number(totals,"workshopJobs"),number(totals,"missingPod"),number(totals,"readyDrivers"),revenue);
    }

    Fleet fleet(Scope scope) {
        var counts=one(scope,"""
            SELECT count(*) AS total,count(*) FILTER (WHERE status='AVAILABLE') AS available,
                count(*) FILTER (WHERE status='BUSY') AS busy,count(*) FILTER (WHERE status='WORKSHOP') AS workshop,
                count(*) FILTER (WHERE status='UNAVAILABLE') AS unavailable
            FROM (%s) cars
            """.formatted(VEHICLES));
        return new Fleet(number(counts,"total"),number(counts,"available"),number(counts,"busy"),number(counts,"workshop"),number(counts,"unavailable"));
    }

    LaneRanking laneRanking(Scope scope,int days,int limit) {
        LocalDate to=scope.today();
        return laneRanking(scope,to.minusDays(days-1L),to,limit);
    }

    LaneRanking laneRanking(Scope scope,LocalDate from,LocalDate to,int limit) {
        List<LaneVolume> lanes=jdbc.query("""
            SELECT min(trim(o.pickup_location)) AS origin,min(trim(o.delivery_location)) AS destination,count(*) AS orders
            FROM transport_orders o
            WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.status NOT IN ('DRAFT','CANCELLED')
              AND o.pickup_at>=:start AND o.pickup_at<:end
              AND trim(o.pickup_location)<>'' AND trim(o.delivery_location)<>''
            GROUP BY lower(trim(o.pickup_location)),lower(trim(o.delivery_location))
            ORDER BY count(*) DESC,lower(trim(o.pickup_location)),lower(trim(o.delivery_location))
            LIMIT :limit
            """,scope.sql().addValue("start",from.atStartOfDay()).addValue("end",to.plusDays(1).atStartOfDay())
                .addValue("limit",limit),(row,index)->new LaneVolume(row.getString("origin"),row.getString("destination"),row.getLong("orders")));
        return new LaneRanking(from,to,lanes);
    }

    List<Trend> trends(Scope scope,int days,boolean revenueVisible) {
        String moneyCte=revenueVisible ? """
            , revenue AS (
                SELECT (i.issued_at AT TIME ZONE :timezone)::date AS day,sum(i.net_amount) AS amount
                FROM commercial_invoices i WHERE i.tenant_id=:tenant AND i.branch_id=:branch AND i.status='ISSUED' AND i.currency=:currency
                  AND i.issued_at>=cast(:from AS timestamp) AT TIME ZONE :timezone
                  AND i.issued_at<(cast(:today AS date)+1)::timestamp AT TIME ZONE :timezone
                GROUP BY 1
            )
            """ : "";
        String amount=revenueVisible ? "coalesce(r.amount,0)" : "NULL::numeric";
        String join=revenueVisible ? " LEFT JOIN revenue r ON r.day=series.day" : "";
        String sql="""
            WITH series AS (
                SELECT CAST(:from AS date)+n AS day FROM generate_series(0,cast(:days AS integer)-1) x(n)
            ), finished AS (
                SELECT completed.delivered_at::date AS day,count(*) AS total
                """+FINISHED+"""
                GROUP BY 1
            ), orders AS (
                SELECT o.pickup_at::date AS day,count(*) AS total
                """+PICKUPS+"""
                GROUP BY 1
            )
            """+moneyCte+"""
            SELECT series.day,coalesce(f.total,0) AS completed,coalesce(o.total,0) AS pickups,%s AS revenue
            FROM series LEFT JOIN finished f ON f.day=series.day LEFT JOIN orders o ON o.day=series.day %s
            ORDER BY series.day
            """.formatted(amount,join);
        return jdbc.query(sql,scope.sql().addValue("from",scope.today().minusDays(days-1L)).addValue("days",days),
            (rs,n)->new Trend(rs.getObject("day",LocalDate.class),rs.getLong("completed"),rs.getLong("pickups"),rs.getBigDecimal("revenue")));
    }

    static final String RECENT_TRIP_SELECT = """
            SELECT t.id,t.reference,t.updated_at,v.code AS vehicle_code,d.name AS driver_name,r.route_name,
                orders.order_reference,orders.order_count,origin.location AS origin,destination.location AS destination
            FROM transport_trips t
            LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
            LEFT JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id)=(t.tenant_id,t.branch_id,t.driver_id)
            LEFT JOIN transport_routes r ON (r.tenant_id,r.branch_id,r.trip_id)=(t.tenant_id,t.branch_id,t.id)
            LEFT JOIN LATERAL (
                SELECT min(o.reference) AS order_reference,count(*) AS order_count
                FROM transport_trip_orders x JOIN transport_orders o
                    ON (o.tenant_id,o.branch_id,o.id)=(x.tenant_id,x.branch_id,x.order_id)
                WHERE (x.tenant_id,x.branch_id,x.trip_id)=(t.tenant_id,t.branch_id,t.id)
            ) orders ON true
            LEFT JOIN LATERAL (
                SELECT s.location FROM transport_stops s
                WHERE (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id) ORDER BY s.sequence LIMIT 1
            ) origin ON true
            LEFT JOIN LATERAL (
                SELECT s.location FROM transport_stops s
                WHERE (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id) ORDER BY s.sequence DESC LIMIT 1
            ) destination ON true
            WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.status<>'CANCELLED'
            """;

    List<RecentTrip> recentTrips(Scope scope) {
        return jdbc.query("""
            WITH page AS MATERIALIZED (
                SELECT id FROM transport_trips WHERE tenant_id=:tenant AND branch_id=:branch AND status<>'CANCELLED'
                ORDER BY updated_at DESC,id DESC LIMIT 3
            )
            """ + RECENT_TRIP_SELECT + " AND t.id IN (SELECT id FROM page) ORDER BY t.updated_at DESC,t.id DESC",
            scope.sql(),(rs,n)->new RecentTrip(rs.getObject("id",UUID.class),rs.getString("reference"),
            rs.getString("order_reference"),rs.getLong("order_count"),rs.getString("vehicle_code"),rs.getString("driver_name"),
            rs.getString("route_name"),rs.getString("origin"),rs.getString("destination")));
    }

    List<Map<String,Object>> moving(Scope scope) {
        String subset = "WITH preview AS MATERIALIZED (" + LIVE_KEYS + " ORDER BY " + LIVE_ORDER + " LIMIT 300)";
        return rows(scope, scope.sql(), subset + " SELECT r.* FROM (" + TRIP_SELECT
            + " AND t.id IN (SELECT id FROM preview)) r ORDER BY " + LIVE_ORDER);
    }

    List<VehiclePosition> attachLivePositions(Scope scope, List<Map<String,Object>> trips) {
        Set<UUID> assigned = new HashSet<>();
        for (var trip : trips) {
            if (trip.get("vehicleId") instanceof UUID vehicle) assigned.add(vehicle);
        }
        List<VehiclePosition> positions = readPositions(scope,assigned,false);
        var byVehicle = new HashMap<UUID,GpsPosition>();
        for (var row : positions) byVehicle.put(row.vehicleId(),row.position());
        for (var trip : trips) trip.put("position",byVehicle.get(trip.get("vehicleId")));
        return positions;
    }

    private List<VehiclePosition> readPositions(Scope scope,Set<UUID> assigned,boolean assignedOnly) {
        boolean maySeeParked = !assignedOnly && scope.can("fleet.view");
        if (assigned.isEmpty() && !maySeeParked) return List.of();
        var params=scope.sql().addValue("since",scope.fetchedAt().minus(VISIBLE_GPS_POSITION).atOffset(ZoneOffset.UTC));
        if (!assigned.isEmpty()) params.addValue("assigned",assigned);
        String limitToAssigned=maySeeParked ? "" : " AND p.vehicle_id IN (:assigned)";
        String priority=maySeeParked && !assigned.isEmpty() ? "CASE WHEN p.vehicle_id IN (:assigned) THEN 0 ELSE 1 END," : "";
        return jdbc.query("""
            SELECT p.vehicle_id,v.code,p.latitude,p.longitude,p.observed_at,p.applied_at,p.speed_kph,p.heading_degrees
            FROM integration_gps_vehicle_positions p JOIN transport_resources v
              ON (v.tenant_id,v.branch_id,v.id)=(p.tenant_id,p.branch_id,p.vehicle_id)
            WHERE p.tenant_id=:tenant AND p.branch_id=:branch AND v.kind='VEHICLE' AND p.observed_at >= :since
            """+limitToAssigned+" ORDER BY "+priority+" p.observed_at DESC,p.vehicle_id LIMIT 1000",params,(rs,n)->{
                var observed=rs.getObject("observed_at",OffsetDateTime.class).toInstant();
                var position=new GpsPosition(rs.getBigDecimal("latitude"),rs.getBigDecimal("longitude"),observed,
                    rs.getObject("applied_at",OffsetDateTime.class).toInstant(),rs.getBigDecimal("speed_kph"),
                    rs.getBigDecimal("heading_degrees"),observed.isBefore(scope.fetchedAt().minus(STALE_GPS_POSITION)));
                return new VehiclePosition(rs.getObject("vehicle_id",UUID.class),rs.getString("code"),position);
            });
    }

    Map<String,Object> detail(Scope scope,UUID id,boolean includeCancelled) {
        var args=scope.sql().addValue("id",id);
        List<Map<String,Object>> result=rows(scope,args,TRIP_SELECT+" AND t.id=:id"+
            (includeCancelled ? "" : " AND t.status<>'CANCELLED'"));
        if (result.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Trip not found in this branch");
        var trip=result.getFirst();
        GpsPosition position=null;
        if (GPS_TRIP_STATUSES.contains(trip.get("status")) && trip.get("vehicleId") instanceof UUID vehicle) {
            var fixes=readPositions(scope,Set.of(vehicle),true);
            if (!fixes.isEmpty()) position=fixes.getFirst().position();
        }
        trip.put("position",position);
        trip.put("stops",rows(scope,args,"""
            SELECT id,sequence,type,location,appointment_at,status,arrived_at,completed_at,load_action
            FROM transport_stops WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:id ORDER BY sequence
            """));
        trip.put("events",rows(scope,args,"""
            SELECT id,event_type,note,occurred_at,eta,stop_id FROM transport_events
            WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:id ORDER BY occurred_at DESC,created_at DESC LIMIT 30
            """));
        return trip;
    }

    record RegisterSource(String permission,String sql,String order) { }

    static RegisterSource registerSource(String kind, boolean dated) {
        if (dated) return dailySource(kind);
        return switch (kind) {
            case "recent-trips" -> new RegisterSource("transport.view",RECENT_TRIP_SELECT,"updated_at DESC,id DESC");
            case "live-trips" -> new RegisterSource("transport.view",TRIP_SELECT+" AND t.status IN "+MOVING,LIVE_ORDER);
            case "active-trips" -> new RegisterSource("transport.view",TRIP_SELECT+" AND t.status IN "+MOVING,"reference,id");
            case "on-schedule" -> new RegisterSource("transport.view",TRIP_SELECT+" AND t.status IN "+MOVING+" AND NOT "+DELAYED,"reference,id");
            case "delayed-trips" -> new RegisterSource("transport.view",TRIP_SELECT+" AND t.status IN "+MOVING+" AND "+DELAYED,"reference,id");
            case "available-vehicles" -> new RegisterSource("fleet.view",VEHICLES+" AND r.effective_availability='AVAILABLE'","reference,id");
            case "unavailable-vehicles" -> new RegisterSource("fleet.view",VEHICLES+" AND r.effective_availability IN ('WORKSHOP','UNAVAILABLE')","reference,id");
            case "busy-vehicles" -> new RegisterSource("fleet.view",VEHICLES+" AND r.effective_availability='BUSY'","reference,id");
            case "dispatch-orders","unassigned-orders" -> new RegisterSource("transport.view","""
                SELECT o.id,o.reference,o.status,o.pickup_location,o.delivery_location,o.pickup_at,t.reference AS trip_reference
                """+ORDER_QUEUE+("unassigned-orders".equals(kind)?UNASSIGNED:""),"pickup_at,reference,id");
            case "missing-pod" -> new RegisterSource("transport.view","""
                SELECT o.id,o.reference,o.trip_id,o.status,o.pickup_location,o.delivery_location,o.delivery_at
                """+MISSING_PROOF,"delivery_at,reference,id");
            case "workshop" -> new RegisterSource("fleet_care.view","""
                SELECT w.id,w.code AS reference,w.status,w.priority,w.target_date,w.description,v.code AS subject
                FROM fleet_work_orders w JOIN transport_resources v
                    ON (v.tenant_id,v.branch_id,v.id)=(w.tenant_id,w.branch_id,w.vehicle_id)
                WHERE w.tenant_id=:tenant AND w.branch_id=:branch AND w.status IN
                """+ACTIVE_WORK,"target_date NULLS LAST,reference,id");
            case "issued-revenue" -> new RegisterSource("finance.view",INVOICE_ROWS,"issued_at DESC,reference,id");
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Unknown Control Tower register");
        };
    }

    private static RegisterSource dailySource(String kind) {
        return switch (kind) {
            case "completed-trips" -> new RegisterSource("transport.view","""
                SELECT t.id,t.reference,t.status,t.cargo_description AS description,
                    completed.delivered_at AS delivery_at
                """+FINISHED,"delivery_at DESC,reference,id");
            case "booked-pickups" -> new RegisterSource("transport.view","""
                SELECT o.id,o.reference,o.status,o.pickup_location,o.delivery_location,o.pickup_at
                """+PICKUPS,"pickup_at,reference,id");
            case "issued-revenue" -> new RegisterSource("finance.view",INVOICE_ROWS,"issued_at DESC,reference,id");
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Unknown daily Control Tower register");
        };
    }

    Drill drill(Scope scope,String kind,LocalDate day) {
        if (Set.of("recent-trips","live-trips").contains(kind)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a paged dashboard register");
        }
        var source=registerSource(kind,day!=null);
        require(scope,source.permission());
        var args=scope.sql();
        if (day!=null) args.addValue("from",day).addValue("today",day);
        var records=rows(scope,args,"SELECT r.* FROM ("+source.sql()+") r ORDER BY "+source.order());
        return new Drill(scope.freshness(),kind,records.size(),records);
    }

    static void require(Scope scope,String permission) {
        if (!scope.can(permission)) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"The source workspace is outside your access");
    }

    Map<String,Object> one(Scope scope,String sql) { return rows(scope,scope.sql(),sql).getFirst(); }

    List<Map<String,Object>> rows(Scope scope,MapSqlParameterSource params,String sql) {
        return jdbc.queryForList(sql,params).stream().map(ControlTowerQueries::normalize).toList();
    }

    static long number(Map<String,Object> row,String key) { return ((Number)row.get(key)).longValue(); }

    static Map<String,Object> normalize(Map<String,Object> row) {
        Map<String,Object> result=new LinkedHashMap<>();
        row.forEach((key,value)->{
            String[] parts=key.split("_");
            StringBuilder name=new StringBuilder(parts[0]);
            for (int i=1;i<parts.length;i++) name.append(Character.toUpperCase(parts[i].charAt(0))).append(parts[i].substring(1));
            result.put(name.toString(),switch (value) {
                case Timestamp time -> time.toLocalDateTime();
                case Date day -> day.toLocalDate();
                case null,default -> value;
            });
        });
        return result;
    }
}
