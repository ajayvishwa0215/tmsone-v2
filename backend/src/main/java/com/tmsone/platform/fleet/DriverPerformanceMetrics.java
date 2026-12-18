package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.FleetPerformanceData.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class DriverPerformanceMetrics {
    private static final int EVENT_LIMIT = 50;

    // Evaluate stops at their recorded times so a later driver swap cannot rewrite their attribution.
    private static final String TRIP_ACTIVITY = """
        WITH candidates AS (
            SELECT t.id, t.reference, t.vehicle_id, t.driver_id
            FROM transport_trips t
            WHERE t.tenant_id=:tenant AND t.branch_id=:branch
                AND (t.driver_id=:resource OR EXISTS (
                    SELECT 1 FROM transport_assignment_changes c
                    WHERE c.tenant_id=:tenant AND c.branch_id=:branch AND c.trip_id=t.id AND c.old_driver_id=:resource
                ))
        ), stop_activity AS (
            SELECT t.id AS trip_id,t.reference,t.vehicle_id,t.driver_id,s.type,s.location,s.appointment_at,
                a.kind,a.observed_at,arrival.occurred_at AS arrived_at
            FROM candidates t JOIN transport_stops s ON s.tenant_id=:tenant AND s.branch_id=:branch AND s.trip_id=t.id
            LEFT JOIN LATERAL (
                SELECT min(e.occurred_at) AS occurred_at FROM transport_events e
                WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.trip_id=t.id AND e.stop_id=s.id
                  AND e.event_type='STOP_ARRIVED'
            ) arrival ON true
            CROSS JOIN LATERAL (VALUES ('ARRIVAL',arrival.occurred_at), ('COMPLETION',s.completed_at)) a(kind,observed_at)
            WHERE a.observed_at>=CAST(:from AS date) AND a.observed_at<CAST(:through AS date)+1
              AND (s.arrived_at>=CAST(:from AS date) OR s.completed_at>=CAST(:from AS date))
        ), trip_times AS (
            SELECT t.id AS trip_id,t.reference,t.vehicle_id,t.driver_id,
                min(e.occurred_at) FILTER (WHERE e.event_type='DEPARTED') AS departure_at,
                min(e.occurred_at) FILTER (WHERE e.event_type='DELIVERED') AS delivered_at,
                min(e.occurred_at) FILTER (WHERE e.event_type='DISPATCHED') AS dispatched_at
            FROM candidates t JOIN transport_events e ON e.tenant_id=:tenant AND e.branch_id=:branch AND e.trip_id=t.id
            WHERE e.event_type IN ('DEPARTED','DELIVERED','DISPATCHED')
            GROUP BY t.id,t.reference,t.vehicle_id,t.driver_id
        ), activity AS (
            SELECT trip_id,reference,vehicle_id,driver_id,kind,observed_at,type,location,appointment_at,arrived_at
            FROM stop_activity
            UNION ALL
            SELECT t.trip_id,t.reference,t.vehicle_id,t.driver_id,a.kind,a.observed_at,NULL,NULL,NULL,t.departure_at
            FROM trip_times t
            CROSS JOIN LATERAL (VALUES ('DELIVERED',t.delivered_at), ('DISPATCHED',t.dispatched_at)) a(kind,observed_at)
            WHERE a.observed_at>=CAST(:from AS date) AND a.observed_at<CAST(:through AS date)+1
        ), attributed AS (
            SELECT a.trip_id,a.reference,a.kind,a.observed_at,a.type,a.location,a.appointment_at,
                coalesce(next_change.old_vehicle_id,a.vehicle_id) AS vehicle_id,
                CASE WHEN a.kind IN ('COMPLETION','DELIVERED') AND a.arrived_at<=a.observed_at
                    AND NOT EXISTS (
                        SELECT 1 FROM transport_assignment_changes c
                        WHERE c.tenant_id=:tenant AND c.branch_id=:branch AND c.trip_id=a.trip_id
                          AND c.old_driver_id<>c.new_driver_id
                          AND c.created_at > (a.arrived_at AT TIME ZONE :zone)
                          AND c.created_at <= (a.observed_at AT TIME ZONE :zone)
                    ) THEN extract(epoch FROM (a.observed_at-a.arrived_at))/60 END AS duration_minutes
            FROM activity a
            LEFT JOIN LATERAL (
                SELECT c.old_driver_id,c.old_vehicle_id FROM transport_assignment_changes c
                WHERE c.tenant_id=:tenant AND c.branch_id=:branch AND c.trip_id=a.trip_id
                  AND c.created_at > (a.observed_at AT TIME ZONE :zone)
                ORDER BY c.created_at,c.id LIMIT 1
            ) next_change ON true
            WHERE coalesce(next_change.old_driver_id,a.driver_id)=:resource
        )
        """;

    private static final String EXECUTION_TOTALS = TRIP_ACTIVITY + """
        SELECT count(*) FILTER (WHERE kind='COMPLETION') AS stops,
               count(*) FILTER (WHERE kind='DELIVERED') AS trips,
               count(*) FILTER (WHERE kind='ARRIVAL' AND type='PICKUP' AND appointment_at IS NOT NULL) AS pickup_samples,
               count(*) FILTER (WHERE kind='ARRIVAL' AND type='PICKUP' AND observed_at<=appointment_at) AS pickup_on_time,
               count(*) FILTER (WHERE kind='ARRIVAL' AND type='DELIVERY' AND appointment_at IS NOT NULL) AS delivery_samples,
               count(*) FILTER (WHERE kind='ARRIVAL' AND type='DELIVERY' AND observed_at<=appointment_at) AS delivery_on_time,
               round(avg(duration_minutes) FILTER (WHERE kind='DELIVERED'),1) AS transit,
               count(duration_minutes) FILTER (WHERE kind='DELIVERED') AS transit_samples,
               round(avg(duration_minutes) FILTER (WHERE kind='COMPLETION'),1) AS dwell,
               count(duration_minutes) FILTER (WHERE kind='COMPLETION') AS dwell_samples,
               ARRAY(SELECT DISTINCT r.code FROM attributed a
                   JOIN transport_resources r ON r.tenant_id=:tenant AND r.branch_id=:branch AND r.id=a.vehicle_id
                   ORDER BY r.code LIMIT 12) AS vehicles,
               ARRAY(SELECT DISTINCT coalesce(r.route_name, origin.location || ' → ' || destination.location) AS lane
                   FROM (SELECT DISTINCT trip_id FROM attributed) trips_in_period
                   LEFT JOIN transport_routes r ON r.tenant_id=:tenant AND r.branch_id=:branch AND r.trip_id=trips_in_period.trip_id
                   LEFT JOIN LATERAL (
                       SELECT s.location FROM transport_stops s
                       WHERE s.tenant_id=:tenant AND s.branch_id=:branch AND s.trip_id=trips_in_period.trip_id AND s.type='PICKUP'
                           AND r.route_name IS NULL ORDER BY s.sequence LIMIT 1
                   ) origin ON true
                   LEFT JOIN LATERAL (
                       SELECT s.location FROM transport_stops s
                       WHERE s.tenant_id=:tenant AND s.branch_id=:branch AND s.trip_id=trips_in_period.trip_id AND s.type='DELIVERY'
                           AND r.route_name IS NULL ORDER BY s.sequence DESC LIMIT 1
                   ) destination ON true
                   WHERE r.route_name IS NOT NULL OR (origin.location IS NOT NULL AND destination.location IS NOT NULL)
                   ORDER BY lane LIMIT 12) AS routes
        FROM attributed
        """;

    private static final String EXECUTION_EVENTS = TRIP_ACTIVITY + """
        SELECT CASE type WHEN 'PICKUP' THEN 'latePickup' ELSE 'lateDelivery' END AS kind,
            observed_at AT TIME ZONE :zone AS occurred_at, reference, location
        FROM attributed WHERE kind='ARRIVAL' AND type IN ('PICKUP','DELIVERY') AND observed_at>appointment_at
        ORDER BY observed_at DESC,reference,location LIMIT :eventLimit
        """;

    private static final String INSPECTIONS = """
        WITH recorded_checks AS (
            SELECT i.id,i.trip_id,i.passed,i.brakes_ok,i.tyres_ok,i.recorded_at
            FROM digital_driver_inspections i
            WHERE i.tenant_id=:tenant AND i.branch_id=:branch AND i.driver_id=:resource
                AND i.recorded_at>=:start AND i.recorded_at<:end
        ), inspections AS (
            SELECT DISTINCT ON (trip_id) * FROM recorded_checks ORDER BY trip_id,recorded_at DESC,id DESC
        )
        """;

    private static final String INCIDENTS = """
        SELECT CASE incident_type
            WHEN 'SAFETY' THEN 'safetyIncident'
            WHEN 'BREAKDOWN' THEN 'breakdown'
            WHEN 'CARGO_DAMAGE' THEN 'cargoDamage'
            WHEN 'SITE_ISSUE' THEN 'siteIssue'
            ELSE 'otherIncident'
        END AS kind,i.occurred_at AT TIME ZONE :zone AS occurred_at,t.reference,i.location
        FROM digital_driver_incidents i
        JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(i.tenant_id,i.branch_id,i.trip_id)
        WHERE i.tenant_id=:tenant AND i.branch_id=:branch AND i.driver_id=:resource
            AND i.occurred_at>=CAST(:from AS date) AND i.occurred_at<CAST(:through AS date)+1
        """;

    private final NamedParameterJdbcTemplate jdbc;
    private final PerformanceObservations observations;

    DriverPerformanceMetrics(NamedParameterJdbcTemplate jdbc, PerformanceObservations observations) {
        this.jdbc = jdbc;
        this.observations = observations;
    }

    Observation collect(Scope scope, Period period) {
        var args = scope.parameters(period).addValue("zone", scope.zone().getId()).addValue("eventLimit", EVENT_LIMIT);
        var execution = scope.transport() ? execution(args) : Execution.empty();
        var safety = scope.digital() ? safety(args) : Safety.empty();
        var fuel = scope.care() ? fuel(args) : new Fuel(null, 0);
        var evidence = observations.collect(scope, period, true);
        var eventCounts = evidence.eventCounts();
        var metrics = new ArrayList<Metric>();
        metrics.add(new Metric("preTripChecks", "safety", safety.checks(), "count", null));
        metrics.add(new Metric("preTripPassRate", "safety", rate(safety.passed(), safety.checks()), "percent", safety.checks()));
        metrics.add(new Metric("safetyIncidents", "safety", scope.digital() ? safety.count("safetyIncident") : null, "count", null));
        metrics.add(new Metric("speedingEvents", "safety", eventCounts.get("speeding"), "count", null));
        metrics.add(new Metric("harshBraking", "safety", eventCounts.get("harshBraking"), "count", null));
        metrics.add(new Metric("harshAcceleration", "safety", eventCounts.get("harshAcceleration"), "count", null));
        metrics.add(new Metric("harshCornering", "safety", eventCounts.get("harshCornering"), "count", null));
        metrics.add(new Metric("followingDistanceEvents", "safety", eventCounts.get("followingDistance"), "count", null));
        metrics.add(new Metric("trafficViolations", "safety", eventCounts.get("trafficViolation"), "count", null));
        metrics.add(new Metric("dutyCompliance", "safety", evidence.dutyCompliance(), "percent", evidence.dutyDays()));
        metrics.add(new Metric("fuelFilledLitres", "fuel", fuel.litres(), "litres", scope.care() ? fuel.fills() : null));
        metrics.add(new Metric("driverFuelEfficiency", "fuel", evidence.fuelEfficiency(), "kmPerL", null));
        metrics.add(new Metric("idleHours", "fuel", hours(evidence.idleMinutes()), "hours", null));
        boolean inspected = safety.checks() != null && safety.checks() > 0;
        metrics.add(new Metric("brakeDefects", "fuel", inspected ? safety.brakes() : null, "count", safety.checks()));
        metrics.add(new Metric("tyreDefects", "fuel", inspected ? safety.tyres() : null, "count", safety.checks()));
        metrics.add(new Metric("completedTrips", "execution", execution.trips(), "count", null));
        metrics.add(new Metric("completedStops", "execution", execution.stops(), "count", null));
        metrics.add(new Metric("onTimePickup", "execution", rate(execution.pickupOnTime(), execution.pickupSamples()),
            "percent", execution.pickupSamples()));
        metrics.add(new Metric("onTimeDelivery", "execution", rate(execution.deliveryOnTime(), execution.deliverySamples()),
            "percent", execution.deliverySamples()));
        metrics.add(new Metric("averageTransitMinutes", "execution", execution.transit(), "minutes", execution.transitSamples()));
        metrics.add(new Metric("averageDwellMinutes", "execution", execution.dwell(), "minutes", execution.dwellSamples()));

        var scored = metrics.stream().filter(metric -> metric.value() != null
            && List.of("preTripPassRate", "onTimePickup", "onTimeDelivery").contains(metric.key())).toList();
        var score = scored.isEmpty() ? null : new Score(
            scored.stream().mapToDouble(metric -> metric.value().doubleValue()).average().orElseThrow(),
            scored.stream().map(Metric::key).toList());

        var counts = new LinkedHashMap<>(safety.incidents());
        if (scope.transport()) {
            counts.put("latePickup", execution.pickupSamples() - execution.pickupOnTime());
            counts.put("lateDelivery", execution.deliverySamples() - execution.deliveryOnTime());
        }
        if (scope.digital()) counts.put("failedPreTripCheck", safety.failedAttempts());
        eventCounts.forEach((kind, total) -> { if (total > 0) counts.put(kind, total); });

        var exceptions = new ArrayList<>(evidence.exceptions());
        if (scope.transport()) exceptions.addAll(jdbc.query(EXECUTION_EVENTS, args, DriverPerformanceMetrics::exception));
        if (scope.digital()) exceptions.addAll(safetyExceptions(args));
        exceptions.sort(Comparator.comparing(ExceptionEvent::at).reversed());
        return new Observation(List.copyOf(metrics), exceptions.stream().limit(EVENT_LIMIT).toList(),
            actions(scope, counts, safety, score), execution.vehicles(), execution.routes(), score, Map.copyOf(counts), evidence.sampleData());
    }

    private Execution execution(MapSqlParameterSource args) {
        return jdbc.queryForObject(EXECUTION_TOTALS, args, (rs, row) -> new Execution(
            rs.getInt("trips"), rs.getInt("stops"), rs.getInt("pickup_samples"), rs.getInt("pickup_on_time"),
            rs.getInt("delivery_samples"), rs.getInt("delivery_on_time"), rs.getBigDecimal("transit"), rs.getInt("transit_samples"),
            rs.getBigDecimal("dwell"), rs.getInt("dwell_samples"), strings(rs.getArray("vehicles")), strings(rs.getArray("routes"))));
    }

    private Safety safety(MapSqlParameterSource args) {
        var incidents = new LinkedHashMap<String, Integer>();
        jdbc.query("SELECT kind,count(*) AS total FROM (" + INCIDENTS + ") incidents GROUP BY kind", args, rs -> {
            incidents.put(rs.getString("kind"), rs.getInt("total"));
        });
        return jdbc.queryForObject(INSPECTIONS + """
            SELECT count(*) AS checks, count(*) FILTER (WHERE passed) AS passed,
                   count(*) FILTER (WHERE NOT brakes_ok) AS brakes, count(*) FILTER (WHERE NOT tyres_ok) AS tyres,
                   (SELECT count(*) FROM recorded_checks WHERE NOT passed) AS failed_attempts
            FROM inspections
            """, args, (rs, row) -> new Safety(rs.getInt("checks"), rs.getInt("passed"),
                rs.getInt("brakes"), rs.getInt("tyres"), rs.getInt("failed_attempts"), incidents));
    }

    private List<ExceptionEvent> safetyExceptions(MapSqlParameterSource args) {
        return jdbc.query(INSPECTIONS + """
            SELECT 'failedPreTripCheck' AS kind,i.recorded_at AS occurred_at,t.reference,pickup.location
            FROM recorded_checks i JOIN transport_trips t ON t.tenant_id=:tenant AND t.branch_id=:branch AND t.id=i.trip_id
            LEFT JOIN LATERAL (
                SELECT s.location FROM transport_stops s
                WHERE s.tenant_id=:tenant AND s.branch_id=:branch AND s.trip_id=i.trip_id AND s.type='PICKUP'
                ORDER BY s.sequence LIMIT 1
            ) pickup ON true
            WHERE NOT i.passed
            UNION ALL
            """ + INCIDENTS + " ORDER BY occurred_at DESC,reference,location LIMIT :eventLimit",
            args, DriverPerformanceMetrics::exception);
    }

    private Fuel fuel(MapSqlParameterSource args) {
        return jdbc.queryForObject("""
            SELECT sum(litres) AS litres,count(*) AS fills
            FROM fleet_fuel_fills
            WHERE tenant_id=:tenant AND branch_id=:branch AND driver_id=:resource
                AND filled_at>=:start AND filled_at<:end AND fuel_type IN ('DIESEL','PETROL')
            """, args, (rs, row) -> new Fuel(rs.getBigDecimal("litres"),rs.getInt("fills")));
    }

    private static List<String> actions(Scope scope, Map<String, Integer> counts, Safety safety, Score score) {
        var actions = new ArrayList<String>();
        if (counts.getOrDefault("latePickup", 0) + counts.getOrDefault("lateDelivery", 0) > 0) {
            actions.add("reviewStopScheduling");
        }
        if (counts.getOrDefault("failedPreTripCheck", 0) > 0) actions.add("coachPreTripChecks");
        if (safety.count("safetyIncident") > 0) actions.add("reviewSafetyIncidents");
        if (List.of("speeding", "harshBraking", "harshAcceleration", "harshCornering", "followingDistance", "trafficViolation")
                .stream().anyMatch(kind -> counts.getOrDefault(kind, 0) > 0)) actions.add("reviewDrivingEvents");
        if (counts.getOrDefault("dutyLimit", 0) > 0) actions.add("reviewDutyLogs");
        if (scope.digital() && safety.brakes() + safety.tyres() > 0) actions.add("inspectWearItems");
        if ((scope.transport() || scope.digital()) && score == null) actions.add("captureMoreDriverData");
        return List.copyOf(actions);
    }

    private static Double rate(Integer numerator, Integer denominator) {
        return denominator == null || denominator == 0 ? null : 100.0 * numerator / denominator;
    }

    private static BigDecimal hours(Number minutes) {
        return minutes == null ? null : new BigDecimal(minutes.toString()).divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP);
    }

    private static ExceptionEvent exception(ResultSet rs, int row) throws SQLException {
        return new ExceptionEvent(rs.getString("kind"),rs.getObject("occurred_at", OffsetDateTime.class),
            rs.getString("reference"),rs.getString("location"));
    }

    private static List<String> strings(Array values) throws SQLException {
        try {
            return Arrays.stream((Object[]) values.getArray()).map(Object::toString).toList();
        } finally {
            values.free();
        }
    }

    private record Safety(Integer checks, Integer passed, Integer brakes, Integer tyres, Integer failedAttempts,
            Map<String, Integer> incidents) {
        static Safety empty() { return new Safety(null, null, null, null, null, Map.of()); }
        int count(String kind) { return incidents.getOrDefault(kind, 0); }
    }

    private record Fuel(Number litres, int fills) {}

    private record Execution(Integer trips, Integer stops, Integer pickupSamples, Integer pickupOnTime,
            Integer deliverySamples, Integer deliveryOnTime, Number transit, Integer transitSamples, Number dwell, Integer dwellSamples,
            List<String> vehicles,List<String> routes) {
        static Execution empty() {
            return new Execution(null, null, null, null, null, null, null, null, null, null, List.of(), List.of());
        }
    }
}
