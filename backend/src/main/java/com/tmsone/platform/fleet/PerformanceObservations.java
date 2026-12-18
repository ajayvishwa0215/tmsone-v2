package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.FleetPerformanceData.*;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class PerformanceObservations {
    private static final String DAILY = """
        WITH evidence AS (
            SELECT d.*,
                min(source) FILTER (WHERE :tracking AND (num_nonnulls(engine_seconds,idle_seconds,latest_speed_kph)>0
                    OR driving_events_observed)) OVER day AS gps_source,
                min(source) FILTER (WHERE :care AND fuel_litres IS NOT NULL) OVER day AS fuel_source,
                min(source) FILTER (WHERE :digital AND duty_minutes IS NOT NULL) OVER day AS duty_source,
                min(source) FILTER (WHERE :digital AND traffic_observed) OVER day AS traffic_source
            FROM fleet_performance_daily d
            WHERE tenant_id=:tenant AND branch_id=:branch AND %s=:resource AND observed_on BETWEEN :from AND :through
              AND (source='RECORDED' OR :includeSamples)
            WINDOW day AS (PARTITION BY observed_on)
        )
        SELECT round(sum(engine_seconds) FILTER (WHERE source=gps_source)/3600.0,2) AS runtime,
               round(sum(idle_seconds) FILTER (WHERE source=gps_source)/60.0,2) AS idle_time,
               sum(fuel_litres) FILTER (WHERE source=fuel_source) AS fuel,
               CASE WHEN :efficiency THEN round(
                   sum(distance_km) FILTER (WHERE source=fuel_source AND fuel_litres>0 AND distance_km IS NOT NULL) /
                   nullif(sum(fuel_litres) FILTER (WHERE source=fuel_source AND fuel_litres>0 AND distance_km IS NOT NULL),0),2)
               END AS efficiency,
               (array_agg(latest_speed_kph ORDER BY observed_on DESC,vehicle_id,driver_id)
                   FILTER (WHERE source=gps_source AND latest_speed_kph IS NOT NULL))[1] AS latest_speed,
               round(100.0*count(*) FILTER (WHERE source=duty_source AND duty_minutes<=duty_limit_minutes) /
                   nullif(count(duty_minutes) FILTER (WHERE source=duty_source),0),2) AS duty_compliance,
               CASE WHEN :digital THEN (count(duty_minutes) FILTER (WHERE source=duty_source))::int END AS duty_days,
               coalesce(bool_or(driving_events_observed) FILTER (WHERE source=gps_source),false) AS driving_covered,
               coalesce(bool_or(traffic_observed) FILTER (WHERE source=traffic_source),false) AS traffic_covered,
               coalesce(bool_or('SAMPLE' IN (gps_source,fuel_source,duty_source,traffic_source)),false) AS sample_data
        FROM evidence
        """;

    private static final String EVENT_SCOPE = """
        FROM fleet_performance_events
        WHERE tenant_id=:tenant AND branch_id=:branch AND %s=:resource AND occurred_at>=:start AND occurred_at<:end
          AND (source='RECORDED' OR :includeSamples)
          AND ((:tracking AND event_type NOT IN ('TRAFFIC_VIOLATION','DUTY_LIMIT'))
            OR (:digital AND event_type IN ('TRAFFIC_VIOLATION','DUTY_LIMIT')))
        """;

    private final NamedParameterJdbcTemplate jdbc;
    private final boolean includeSamples;

    PerformanceObservations(NamedParameterJdbcTemplate jdbc,
            @Value("${tmsone.fleet.performance.include-samples:false}") boolean includeSamples) {
        this.jdbc = jdbc;
        this.includeSamples = includeSamples;
    }

    Evidence collect(Scope scope, Period period, boolean driver) {
        String subject = driver ? "driver_id" : "vehicle_id";
        boolean digital = driver && scope.digital();
        var params = scope.parameters(period)
            .addValue("tracking", scope.tracking())
            .addValue("care", scope.care())
            .addValue("digital", digital)
            .addValue("efficiency", scope.care() && (scope.tracking() || !driver))
            .addValue("includeSamples", includeSamples);

        // Recorded evidence has priority for each source type and day, without suppressing unrelated evidence.
        var daily = jdbc.queryForObject(DAILY.formatted(subject), params, (rs, row) -> new Daily(
            rs.getBigDecimal("runtime"), rs.getBigDecimal("idle_time"), rs.getBigDecimal("fuel"),
            rs.getBigDecimal("efficiency"), rs.getBigDecimal("latest_speed"), rs.getBigDecimal("duty_compliance"),
            rs.getObject("duty_days", Integer.class), rs.getBoolean("driving_covered"), rs.getBoolean("traffic_covered"),
            rs.getBoolean("sample_data")));
        var counts = new LinkedHashMap<String, Integer>();
        if (daily.drivingCovered()) {
            for (String kind : List.of("speeding", "harshBraking", "harshAcceleration", "harshCornering",
                    "followingDistance", "routeDeviation", "geofenceDeviation")) counts.put(kind, 0);
        }
        if (daily.trafficCovered()) counts.put("trafficViolation", 0);
        if (daily.dutyDays() != null && daily.dutyDays() > 0) counts.put("dutyLimit", 0);

        String eventScope = EVENT_SCOPE.formatted(subject);
        var eventTotals = jdbc.query("SELECT event_type, count(*)::int AS total, bool_or(source='SAMPLE') AS sample_data "
                + eventScope + " GROUP BY event_type", params, (rs, row) -> new EventTotal(
                    eventName(rs.getString("event_type")), rs.getInt("total"), rs.getBoolean("sample_data")));
        eventTotals.forEach(total -> counts.put(total.kind(), total.count()));
        List<ExceptionEvent> exceptions = eventTotals.isEmpty() ? List.of() : jdbc.query(
            "SELECT event_type,occurred_at,reference,location,source " + eventScope
                + " ORDER BY occurred_at DESC,reference LIMIT 50", params, (rs, row) -> new ExceptionEvent(
                    eventName(rs.getString("event_type")), rs.getObject("occurred_at", OffsetDateTime.class),
                    rs.getString("reference"), rs.getString("location"), rs.getString("source")));
        return new Evidence(daily.runtime(), daily.idleTime(), daily.fuel(), daily.efficiency(), daily.latestSpeed(),
            daily.dutyCompliance(), daily.dutyDays(), Map.copyOf(counts), exceptions,
            daily.sampleData() || eventTotals.stream().anyMatch(EventTotal::sampleData));
    }

    private static String eventName(String type) {
        StringBuilder name = new StringBuilder();
        for (String part : type.toLowerCase(Locale.ROOT).split("_")) {
            if (name.isEmpty()) name.append(part);
            else name.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return name.toString();
    }

    private record Daily(BigDecimal runtime, BigDecimal idleTime, BigDecimal fuel, BigDecimal efficiency,
                         BigDecimal latestSpeed, BigDecimal dutyCompliance, Integer dutyDays,
                         boolean drivingCovered, boolean trafficCovered, boolean sampleData) {}
    private record EventTotal(String kind, int count, boolean sampleData) {}
    record Evidence(Number runningHours, Number idleMinutes, Number fuelLitres, Number fuelEfficiency,
                    Number latestSpeedKph, Number dutyCompliance, Integer dutyDays, Map<String,Integer> eventCounts,
                    List<ExceptionEvent> exceptions, boolean sampleData) {}
}
