package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.FleetPerformanceData.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class VehiclePerformanceMetrics {
    private static final String VEHICLE_TRIPS = """
        WITH vehicle_trips AS (
            SELECT t.*, changed.old_vehicle_id, changed.created_at AS changed_at
            FROM transport_trips t
            LEFT JOIN LATERAL (
                SELECT c.old_vehicle_id,c.created_at FROM transport_assignment_changes c
                WHERE (c.tenant_id,c.branch_id,c.trip_id)=(t.tenant_id,t.branch_id,t.id)
                    AND c.old_vehicle_id<>c.new_vehicle_id
                ORDER BY c.created_at,c.id FETCH FIRST 1 ROW ONLY
            ) changed ON true
            WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.status<>'CANCELLED'
                AND (:resource IN (t.vehicle_id,t.trailer_id) OR EXISTS (
                    SELECT 1 FROM transport_assignment_changes h
                    WHERE (h.tenant_id,h.branch_id,h.trip_id)=(t.tenant_id,t.branch_id,t.id)
                        AND h.old_vehicle_id=:resource
                ))
        )
        """;
    private static final String ATTRIBUTED_STOPS = VEHICLE_TRIPS + """
        , stops AS (
            SELECT t.reference,s.location,s.arrived_at,s.appointment_at
            FROM vehicle_trips t
            JOIN transport_stops s ON (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id)
            LEFT JOIN LATERAL (
                SELECT c.old_vehicle_id FROM transport_assignment_changes c
                WHERE (c.tenant_id,c.branch_id,c.trip_id)=(t.tenant_id,t.branch_id,t.id)
                    AND c.old_vehicle_id<>c.new_vehicle_id
                    AND c.created_at>(s.arrived_at AT TIME ZONE :zone)
                ORDER BY c.created_at,c.id FETCH FIRST 1 ROW ONLY
            ) changed ON true
            WHERE s.type IN ('PICKUP','DELIVERY') AND s.appointment_at IS NOT NULL
                AND s.arrived_at>=:startLocal AND s.arrived_at<:endLocal
                AND :resource IN (coalesce(changed.old_vehicle_id,t.vehicle_id),t.trailer_id)
                AND (s.arrived_at IS DISTINCT FROM s.completed_at OR EXISTS (
                    SELECT 1 FROM transport_events e
                    WHERE (e.tenant_id,e.branch_id,e.trip_id,e.stop_id)=(s.tenant_id,s.branch_id,s.trip_id,s.id)
                        AND e.event_type='STOP_ARRIVED'
                ))
        )
        """;
    private static final String INSPECTIONS_DUE = """
        FROM fleet_compliance_records c
        WHERE c.tenant_id=:tenant AND c.branch_id=:branch AND c.resource_id=:resource
            AND c.record_type='INSPECTION' AND c.status<>'RESOLVED'
            AND coalesce(CASE WHEN c.status='VALID' THEN c.valid_until END,c.due_date) BETWEEN :from AND :through
        """;
    private static final String SERVICES = """
        FROM fleet_service_schedules s
        LEFT JOIN fleet_work_orders w ON (w.tenant_id,w.branch_id,w.id)=(s.tenant_id,s.branch_id,s.work_order_id)
        WHERE s.tenant_id=:tenant AND s.branch_id=:branch AND s.vehicle_id=:resource AND s.status<>'CANCELLED'
        """;
    private static final String SERVICES_DUE = """
        AND s.due_date BETWEEN :from AND :through AND w.status IS DISTINCT FROM 'COMPLETED'
        """;
    private static final String BREAKDOWNS = """
        FROM fleet_work_orders w
        WHERE w.tenant_id=:tenant AND w.branch_id=:branch AND w.vehicle_id=:resource AND w.status<>'CANCELLED'
            AND w.category='BREAKDOWN' AND w.breakdown_at>=:startLocal AND w.breakdown_at<:endLocal
        """;
    private final NamedParameterJdbcTemplate jdbc;
    private final PerformanceObservations observations;

    VehiclePerformanceMetrics(NamedParameterJdbcTemplate jdbc, PerformanceObservations observations) {
        this.jdbc = jdbc;
        this.observations = observations;
    }

    Observation collect(Scope scope, Period period) {
        MapSqlParameterSource p = scope.parameters(period)
            .addValue("zone", scope.zone().getId())
            .addValue("startLocal", period.from().atStartOfDay())
            .addValue("endLocal", period.through().plusDays(1).atStartOfDay());

        Meter meter = meter(p);
        Availability availability = availability(p);
        Trips trips = scope.transport() ? trips(p) : null;
        StopTimeliness stops = scope.transport() ? stopTimeliness(p) : null;
        Fuel fuel = scope.care() ? fuel(p) : null;
        Costs costs = scope.care() ? costs(p) : null;
        Workshop workshop = scope.care() ? workshop(p) : null;
        var evidence = observations.collect(scope, period, false);
        boolean measuredFromFills = fuel != null && fuel.measuredLitres() != null;
        Number measuredFuel = measuredFromFills ? fuel.measuredLitres() : evidence.fuelLitres();
        Number efficiency = measuredFromFills ? fuel.efficiency() : evidence.fuelEfficiency();
        Integer fuelIntervals = measuredFromFills ? fuel.intervals() : null;
        var eventCounts = evidence.eventCounts();
        Integer harshEventTotal = harshEvents(eventCounts);
        Long inspectionsDue = count("SELECT count(*) " + INSPECTIONS_DUE, p);
        BigDecimal gpsSpeed = scope.tracking() ? jdbc.query("""
            SELECT speed_kph FROM integration_gps_vehicle_positions
            WHERE tenant_id=:tenant AND branch_id=:branch AND vehicle_id=:resource AND observed_at>=:start AND observed_at<:end
            """, p, (rs, row) -> rs.getBigDecimal(1)).stream().filter(Objects::nonNull).findFirst().orElse(null) : null;
        List<Metric> metrics = List.of(
            new Metric("distanceKm", "movement", meter.distance(), "km", meter.samples()),
            new Metric("plannedTrips", "movement", trips == null ? null : trips.planned(), "count", null),
            new Metric("dispatchedTrips", "movement", trips == null ? null : trips.dispatched(), "count", null),
            new Metric("completedTrips", "movement", trips == null ? null : trips.completed(), "count", null),
            new Metric("plannedRouteKm", "movement", trips == null ? null : trips.routeKm(), "km", trips == null ? null : trips.routes()),
            new Metric("tripElapsedHours", "movement", trips == null ? null : trips.elapsedHours(), "hours", trips == null ? null : trips.elapsedTrips()),
            new Metric("onTimeStopsPercent", "movement", stops == null ? null : stops.onTimePercent(), "percent", stops == null ? null : stops.samples()),
            new Metric("runningHours", "movement", evidence.runningHours(), "hours", null),
            new Metric("uptimePercent", "movement", availability.uptimePercent(), "percent", null),
            new Metric("recordedAvailabilityHours", "movement", availability.hours(), "hours", null),
            new Metric("fuelLitres", "fuel", fuel == null ? null : fuel.litres(), "litres", fuel == null ? null : fuel.fills()),
            new Metric("measuredFuelLitres", "fuel", measuredFuel, "litres", fuelIntervals),
            new Metric("fuelEfficiency", "fuel", efficiency, "kmPerL", fuelIntervals),
            new Metric("fuelSpend", "fuel", fuel == null ? null : fuel.spend(), "currency", null),
            new Metric("idleMinutes", "fuel", evidence.idleMinutes(), "minutes", null),
            new Metric("operatingCost", "fuel", costs == null ? null : costs.operating(), "currency", null),
            new Metric("costPerKm", "fuel", costs == null ? null : perKilometre(costs.operating(), meter.distance()), "currencyPerKm", null),
            new Metric("maintenanceSpend", "fuel", costs == null ? null : costs.maintenance(), "currency", null),
            new Metric("breakdownSpend", "fuel", costs == null ? null : costs.breakdown(), "currency", null),
            new Metric("breakdowns", "safety", workshop == null ? null : workshop.breakdowns(), "count", null),
            new Metric("inspectionsCompleted", "safety", workshop == null ? null : workshop.inspections(), "count", null),
            new Metric("inspectionsDue", "safety", inspectionsDue, "count", null),
            new Metric("servicesDue", "safety", workshop == null ? null : workshop.servicesDue(), "count", null),
            new Metric("serviceCompleted", "safety", workshop == null ? null : workshop.servicesCompleted(), "count", null),
            new Metric("speedingEvents", "safety", eventCounts.get("speeding"), "count", null),
            new Metric("harshDrivingEvents", "safety", harshEventTotal, "count", null),
            new Metric("routeDeviations", "safety", eventCounts.get("routeDeviation"), "count", null),
            new Metric("geofenceDeviations", "safety", eventCounts.get("geofenceDeviation"), "count", null),
            new Metric("latestGpsSpeed", "safety", gpsSpeed == null ? evidence.latestSpeedKph() : gpsSpeed, "kph", null)
        );
        List<ExceptionEvent> exceptions = new ArrayList<>(evidence.exceptions());
        List<String> actions = new ArrayList<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        eventCounts.forEach((kind, total) -> { if (total > 0) counts.put(kind, total); });
        if (eventCounts.getOrDefault("speeding", 0) > 0 || (harshEventTotal != null && harshEventTotal > 0)) {
            actions.add("reviewDrivingEvents");
        }
        if (eventCounts.getOrDefault("routeDeviation", 0) + eventCounts.getOrDefault("geofenceDeviation", 0) > 0) {
            actions.add("reviewRouteDeviations");
        }
        if (stops != null && stops.late() > 0) {
            addExceptions(p, scope.zone(), "lateStop", stops.late(), ATTRIBUTED_STOPS + """
                SELECT arrived_at,reference,location FROM stops WHERE arrived_at>appointment_at
                ORDER BY arrived_at DESC,reference,location LIMIT 50
                """, "reviewVehicleSchedule", exceptions, actions, counts);
        }
        if (workshop != null && workshop.breakdowns() > 0) {
            addExceptions(p, scope.zone(), "breakdown", workshop.breakdowns(),
                "SELECT w.breakdown_at,w.code,w.breakdown_location " + BREAKDOWNS + " ORDER BY w.breakdown_at DESC,w.code LIMIT 50",
                "reviewBreakdowns", exceptions, actions, counts);
        }
        if (inspectionsDue > 0) {
            addExceptions(p, scope.zone(), "inspectionDue", inspectionsDue, """
                SELECT coalesce(CASE WHEN c.status='VALID' THEN c.valid_until END,c.due_date)::timestamp,
                    c.reference,NULL::text
                """ + INSPECTIONS_DUE + " ORDER BY 1 DESC,c.reference LIMIT 50",
                "checkInspectionRenewal", exceptions, actions, counts);
        }
        if (workshop != null && workshop.servicesDue() > 0) {
            addExceptions(p, scope.zone(), "serviceDue", workshop.servicesDue(),
                "SELECT s.due_date::timestamp,s.code,s.workshop " + SERVICES + SERVICES_DUE + " ORDER BY 1 DESC,s.code LIMIT 50",
                "scheduleVehicleService", exceptions, actions, counts);
        }
        return new Observation(metrics, exceptions.stream().sorted(Comparator.comparing(ExceptionEvent::at).reversed())
            .limit(50).toList(), actions, List.of(), trips == null ? List.of() : trips.lanes(), null, counts, evidence.sampleData());
    }

    private static Integer harshEvents(Map<String, Integer> counts) {
        var totals = List.of("harshBraking", "harshAcceleration", "harshCornering").stream()
            .map(counts::get).filter(Objects::nonNull).mapToInt(Integer::intValue).summaryStatistics();
        return totals.getCount() == 0 ? null : Math.toIntExact(totals.getSum());
    }

    private Meter meter(MapSqlParameterSource p) {
        return jdbc.queryForObject("""
            SELECT CASE WHEN samples>=2 AND last_km>=first_km THEN last_km-first_km END,samples
            FROM (
                SELECT count(*)::int AS samples,(array_agg(kilometres ORDER BY measured_at))[1] AS first_km,
                    (array_agg(kilometres ORDER BY measured_at DESC))[1] AS last_km
                FROM fleet_odometer_readings
                WHERE tenant_id=:tenant AND branch_id=:branch AND vehicle_id=:resource
                    AND measured_at>=:start AND measured_at<:end
            ) endpoints
            """, p, (rs, row) -> new Meter(rs.getObject(1, Long.class), rs.getInt(2)));
    }

    private Availability availability(MapSqlParameterSource p) {
        return jdbc.queryForObject("""
            WITH history AS (
                (SELECT h.id,h.effective_from,h.created_at,h.new_state
                 FROM fleet_availability_history h
                 WHERE h.tenant_id=:tenant AND h.branch_id=:branch AND h.resource_id=:resource AND h.effective_from<:start
                 ORDER BY h.effective_from DESC,h.created_at DESC,h.id DESC LIMIT 1)
                UNION ALL
                SELECT h.id,h.effective_from,h.created_at,h.new_state FROM fleet_availability_history h
                WHERE h.tenant_id=:tenant AND h.branch_id=:branch AND h.resource_id=:resource
                    AND h.effective_from>=:start AND h.effective_from<least(:end,now())
            ), spans AS (
                SELECT new_state,extract(epoch FROM lead(effective_from,1,least(:end,now()))
                    OVER (ORDER BY effective_from,created_at,id)-greatest(effective_from,:start)) AS seconds FROM history
            )
            SELECT round(sum(seconds)/3600,2),
                round(100*sum(CASE WHEN new_state IN ('AVAILABLE','ON_TRIP') THEN seconds ELSE 0 END)/nullif(sum(seconds),0),2)
            FROM spans WHERE seconds>0
            """, p, (rs, row) -> new Availability(rs.getBigDecimal(1), rs.getBigDecimal(2)));
    }

    private Trips trips(MapSqlParameterSource p) {
        return jdbc.queryForObject(VEHICLE_TRIPS + """
            , measured AS (
                SELECT t.trailer_id=:resource OR coalesce(t.old_vehicle_id,t.vehicle_id)=:resource AS assigned_at_start,
                    t.trailer_id=:resource OR t.vehicle_id=:resource AS assigned_at_delivery,
                    t.trailer_id=:resource OR (t.vehicle_id=:resource AND t.changed_at IS NULL) AS continuous_assignment,
                    t.id,t.status,t.planned_dispatch_at,r.route_name,r.distance_km,e.dispatched,e.departed,e.delivered
                FROM vehicle_trips t
                LEFT JOIN transport_routes r ON (r.tenant_id,r.branch_id,r.trip_id)=(t.tenant_id,t.branch_id,t.id)
                CROSS JOIN LATERAL (
                    SELECT min(occurred_at) FILTER (WHERE event_type='DISPATCHED') AS dispatched,
                        min(occurred_at) FILTER (WHERE event_type='DEPARTED') AS departed,
                        min(occurred_at) FILTER (WHERE event_type='DELIVERED') AS delivered
                    FROM transport_events e
                    WHERE (e.tenant_id,e.branch_id,e.trip_id)=(t.tenant_id,t.branch_id,t.id)
                        AND e.event_type IN ('DISPATCHED','DEPARTED','DELIVERED')
                ) e
            ), indicators AS (
                SELECT *,
                    assigned_at_start AND status<>'DRAFT' AND planned_dispatch_at>=:startLocal AND planned_dispatch_at<:endLocal AS planned,
                    assigned_at_start AND dispatched>=:startLocal AND dispatched<:endLocal AS started,
                    assigned_at_delivery AND delivered>=:startLocal AND delivered<:endLocal AS completed
                FROM measured
            )
            SELECT count(*) FILTER (WHERE planned),count(*) FILTER (WHERE started),count(*) FILTER (WHERE completed),
                sum(distance_km) FILTER (WHERE planned),count(distance_km) FILTER (WHERE planned)::int,
                round(sum(extract(epoch FROM delivered-departed))
                    FILTER (WHERE completed AND continuous_assignment AND delivered>=departed)/3600,2),
                count(*) FILTER (WHERE completed AND continuous_assignment AND delivered>=departed)::int,
                ARRAY(SELECT DISTINCT lanes.display_name FROM indicators i
                    LEFT JOIN LATERAL (
                        SELECT location FROM transport_stops
                        WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=i.id AND type='PICKUP'
                        ORDER BY sequence LIMIT 1
                    ) origin ON i.route_name IS NULL
                    LEFT JOIN LATERAL (
                        SELECT location FROM transport_stops
                        WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=i.id AND type='DELIVERY'
                        ORDER BY sequence DESC LIMIT 1
                    ) destination ON i.route_name IS NULL
                    CROSS JOIN LATERAL (VALUES (coalesce(i.route_name,origin.location || ' → ' || destination.location))) lanes(display_name)
                    WHERE (i.planned OR i.started OR i.completed) AND lanes.display_name IS NOT NULL
                    ORDER BY lanes.display_name LIMIT 12)
            FROM indicators
            """, p, (rs, row) -> {
                var lanes = rs.getArray(8);
                try {
                    return new Trips(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getBigDecimal(4),
                        rs.getInt(5), rs.getBigDecimal(6), rs.getInt(7), Arrays.asList((String[]) lanes.getArray()));
                } finally {
                    lanes.free();
                }
            });
    }

    private StopTimeliness stopTimeliness(MapSqlParameterSource p) {
        return jdbc.queryForObject(ATTRIBUTED_STOPS + """
            SELECT round(100.0*count(*) FILTER (WHERE arrived_at<=appointment_at)/nullif(count(*),0),2),
                count(*)::int,count(*) FILTER (WHERE arrived_at>appointment_at)
            FROM stops
            """, p, (rs, row) -> new StopTimeliness(rs.getBigDecimal(1), rs.getInt(2), rs.getLong(3)));
    }

    private Fuel fuel(MapSqlParameterSource p) {
        return jdbc.queryForObject("""
            SELECT sum(litres),sum(total_amount),count(*)::int,
                round(sum(interval_km) FILTER (WHERE efficiency IS NOT NULL)/
                    nullif(sum(interval_litres) FILTER (WHERE efficiency IS NOT NULL),0),2),
                count(efficiency)::int,sum(interval_litres) FILTER (WHERE efficiency IS NOT NULL)
            FROM fleet_fuel_efficiency_history
            WHERE tenant_id=:tenant AND branch_id=:branch AND vehicle_id=:resource
                AND fuel_type<>'ADBLUE' AND filled_at>=:start AND filled_at<:end
            """, p, (rs, row) -> new Fuel(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getInt(3),
                rs.getBigDecimal(4), rs.getInt(5), rs.getBigDecimal(6)));
    }

    private Costs costs(MapSqlParameterSource p) {
        return jdbc.queryForObject("""
            SELECT sum(e.amount),sum(e.amount) FILTER (WHERE e.category IN ('PARTS','LABOUR','MAINTENANCE')),
                sum(e.amount) FILTER (WHERE w.category='BREAKDOWN')
            FROM fleet_cost_entries e
            LEFT JOIN fleet_stock_movements m ON (m.tenant_id,m.branch_id,m.id)=(e.tenant_id,e.branch_id,e.source_id)
                AND e.source_type IN ('PART_ISSUE','PART_RETURN')
            LEFT JOIN fleet_work_orders w ON (w.tenant_id,w.branch_id,w.vehicle_id)=(e.tenant_id,e.branch_id,e.vehicle_id)
                AND w.id=CASE WHEN e.source_type IN ('WORKSHOP_LABOUR','WORKSHOP_EXPENSE') THEN e.source_id ELSE m.job_id END
            WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.vehicle_id=:resource AND e.incurred_on BETWEEN :from AND :through
            """, p, (rs, row) -> new Costs(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getBigDecimal(3)));
    }

    private Workshop workshop(MapSqlParameterSource p) {
        long breakdowns = count("SELECT count(*) " + BREAKDOWNS, p);
        long inspections = count("""
            SELECT count(*) FROM fleet_work_orders
            WHERE tenant_id=:tenant AND branch_id=:branch AND vehicle_id=:resource AND status='COMPLETED'
                AND category='INSPECTION' AND finished_at>=:startLocal AND finished_at<:endLocal
            """, p);
        long due = count("SELECT count(*) " + SERVICES + SERVICES_DUE, p);
        long completed = count("SELECT count(*) " + SERVICES + """
            AND w.status='COMPLETED' AND w.finished_at>=:startLocal AND w.finished_at<:endLocal
            """, p);
        return new Workshop(breakdowns, inspections, due, completed);
    }

    private long count(String sql, MapSqlParameterSource p) {
        return jdbc.queryForObject(sql, p, Long.class);
    }

    private void addExceptions(MapSqlParameterSource p, ZoneId zone, String kind, long count, String sql, String action,
                               List<ExceptionEvent> exceptions, List<String> actions, Map<String, Integer> counts) {
        exceptions.addAll(jdbc.query(sql, p, (rs, row) -> new ExceptionEvent(kind,
            rs.getObject(1, LocalDateTime.class).atZone(zone).toOffsetDateTime(), rs.getString(2), rs.getString(3))));
        counts.put(kind, Math.toIntExact(count));
        actions.add(action);
    }

    private static BigDecimal perKilometre(BigDecimal cost, Long km) {
        return cost == null || km == null || km <= 0 ? null : cost.divide(BigDecimal.valueOf(km), 2, RoundingMode.HALF_UP);
    }

    private record Meter(Long distance, int samples) { }
    private record Availability(BigDecimal hours, BigDecimal uptimePercent) { }
    private record Trips(long planned, long dispatched, long completed, BigDecimal routeKm, int routes,
                         BigDecimal elapsedHours, int elapsedTrips, List<String> lanes) { }
    private record StopTimeliness(BigDecimal onTimePercent, int samples, long late) { }
    private record Fuel(BigDecimal litres, BigDecimal spend, int fills, BigDecimal efficiency, int intervals,
                        BigDecimal measuredLitres) { }
    private record Costs(BigDecimal operating, BigDecimal maintenance, BigDecimal breakdown) { }
    private record Workshop(long breakdowns, long inspections, long servicesDue, long servicesCompleted) { }
}
