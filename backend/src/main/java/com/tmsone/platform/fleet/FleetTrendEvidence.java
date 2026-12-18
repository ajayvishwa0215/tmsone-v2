package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.FleetTrendData.*;

import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class FleetTrendEvidence {
    private static final String DAILY = """
        , evidence AS (
            SELECT w.bucket, d.%s AS resource_id, d.*,
                min(source) FILTER (WHERE :tracking AND (num_nonnulls(engine_seconds,idle_seconds,latest_speed_kph)>0
                    OR driving_events_observed)) OVER day AS gps_source,
                min(source) FILTER (WHERE :care AND fuel_litres IS NOT NULL) OVER day AS fuel_source,
                min(source) FILTER (WHERE :digital AND duty_minutes IS NOT NULL) OVER day AS duty_source
            FROM fleet_performance_daily d JOIN windows w ON d.observed_on BETWEEN w.start_date AND w.end_date
            WHERE d.tenant_id=:tenant AND d.branch_id=:branch AND (d.source='RECORDED' OR :includeSamples)
              AND d.%s IS NOT NULL
            WINDOW day AS (PARTITION BY w.bucket, d.%s, d.observed_on)
        ), measured AS (
            SELECT bucket,resource_id,
                sum(engine_seconds) FILTER (WHERE source=gps_source) / 3600.0 AS engine_hours,
                coalesce(bool_or(source='SAMPLE') FILTER (WHERE source=gps_source AND engine_seconds IS NOT NULL),false) AS engine_sample,
                sum(idle_seconds) FILTER (WHERE source=gps_source) AS idle_seconds,
                coalesce(bool_or(source='SAMPLE') FILTER (WHERE source=gps_source AND idle_seconds IS NOT NULL),false) AS idle_sample,
                sum(distance_km) FILTER (WHERE :efficiency AND source=fuel_source AND fuel_litres>0 AND distance_km IS NOT NULL) AS paired_km,
                sum(fuel_litres) FILTER (WHERE :efficiency AND source=fuel_source AND fuel_litres>0 AND distance_km IS NOT NULL) AS paired_litres,
                coalesce(bool_or(source='SAMPLE') FILTER (
                    WHERE :efficiency AND source=fuel_source AND fuel_litres>0 AND distance_km IS NOT NULL),false) AS fuel_sample,
                100.0 * count(*) FILTER (WHERE source=duty_source AND duty_minutes<=duty_limit_minutes) AS compliant_total,
                count(duty_minutes) FILTER (WHERE source=duty_source) AS duty_days,
                coalesce(bool_or(source='SAMPLE') FILTER (WHERE source=duty_source AND duty_minutes IS NOT NULL),false) AS duty_sample
            FROM evidence GROUP BY bucket,resource_id
        )
        """;

    private static final String VEHICLE = """
        , meter_endpoints AS (
            SELECT w.bucket,o.vehicle_id AS resource_id,count(*) AS readings,
                (array_agg(o.kilometres ORDER BY o.measured_at))[1] AS first_km,
                (array_agg(o.kilometres ORDER BY o.measured_at DESC))[1] AS last_km
            FROM fleet_odometer_readings o JOIN windows w
              ON o.measured_at>=(w.start_date::timestamp AT TIME ZONE :zone)
             AND o.measured_at<((w.end_date+1)::timestamp AT TIME ZONE :zone)
            WHERE o.tenant_id=:tenant AND o.branch_id=:branch
            GROUP BY w.bucket,o.vehicle_id
        ), operating AS (
            SELECT w.bucket,c.vehicle_id AS resource_id,sum(c.amount) AS cost
            FROM fleet_cost_entries c JOIN windows w ON c.incurred_on BETWEEN w.start_date AND w.end_date
            WHERE :care AND c.tenant_id=:tenant AND c.branch_id=:branch
            GROUP BY w.bucket,c.vehicle_id
        ), fills AS (
            SELECT w.bucket,f.vehicle_id AS resource_id,sum(f.litres) AS fill_litres,
                sum(f.interval_km) FILTER (WHERE f.efficiency IS NOT NULL) AS paired_km,
                sum(f.interval_litres) FILTER (WHERE f.efficiency IS NOT NULL) AS paired_litres
            FROM fleet_fuel_efficiency_history f JOIN windows w
              ON f.filled_at>=(w.start_date::timestamp AT TIME ZONE :zone)
             AND f.filled_at<((w.end_date+1)::timestamp AT TIME ZONE :zone)
            WHERE :care AND f.tenant_id=:tenant AND f.branch_id=:branch AND f.fuel_type<>'ADBLUE'
            GROUP BY w.bucket,f.vehicle_id
        ), facts AS (
            SELECT bucket,resource_id,'distanceKm' AS metric,last_km-first_km AS total,NULL::numeric AS weight,false AS sample
            FROM meter_endpoints WHERE readings>=2 AND last_km>=first_km
            UNION ALL SELECT bucket,resource_id,'operatingCost',cost,NULL,false FROM operating
            UNION ALL SELECT bucket,resource_id,'fuelLitres',fill_litres,NULL,false FROM fills
            UNION ALL SELECT bucket,resource_id,'runningHours',engine_hours,NULL,engine_sample FROM measured
            UNION ALL SELECT bucket,resource_id,'idleMinutes',idle_seconds/60.0,NULL,idle_sample FROM measured
            UNION ALL
            SELECT bucket,resource_id,'fuelEfficiency',paired_km,paired_litres,false
            FROM fills WHERE paired_litres>0
            UNION ALL
            SELECT m.bucket,m.resource_id,'fuelEfficiency',m.paired_km,m.paired_litres,m.fuel_sample
            FROM measured m LEFT JOIN fills f USING(bucket,resource_id)
            WHERE m.paired_litres>0 AND f.paired_litres IS NULL
        )
        """;

    private static final String DRIVER = """
        , latest_inspections AS (
            SELECT DISTINCT ON (w.bucket,i.driver_id,i.trip_id) w.bucket,i.driver_id AS resource_id,i.passed
            FROM digital_driver_inspections i JOIN windows w
              ON i.recorded_at>=(w.start_date::timestamp AT TIME ZONE :zone)
             AND i.recorded_at<((w.end_date+1)::timestamp AT TIME ZONE :zone)
            WHERE :digital AND i.tenant_id=:tenant AND i.branch_id=:branch
            ORDER BY w.bucket,i.driver_id,i.trip_id,i.recorded_at DESC,i.id DESC
        ), facts AS (
            SELECT bucket,resource_id,'idleHours' AS metric,idle_seconds/3600.0 AS total,NULL::numeric AS weight,idle_sample AS sample
            FROM measured
            UNION ALL SELECT bucket,resource_id,'driverFuelEfficiency',paired_km,paired_litres,fuel_sample
            FROM measured WHERE paired_litres>0
            UNION ALL SELECT bucket,resource_id,'dutyCompliance',compliant_total,duty_days,duty_sample
            FROM measured WHERE duty_days>0
            UNION ALL
            SELECT bucket,resource_id,'preTripPassRate',100.0*count(*) FILTER (WHERE passed),count(*),false
            FROM latest_inspections GROUP BY bucket,resource_id
        )
        """;

    private static final String RESULT = """
        SELECT f.bucket,f.resource_id,f.metric,f.total,f.weight,f.sample
        FROM facts f JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(:tenant,:branch,f.resource_id)
        WHERE r.kind=:kind AND f.total IS NOT NULL
        """;

    private final NamedParameterJdbcTemplate jdbc;
    private final boolean includeSamples;

    FleetTrendEvidence(NamedParameterJdbcTemplate jdbc,
            @Value("${tmsone.fleet.performance.include-samples:false}") boolean includeSamples) {
        this.jdbc = jdbc;
        this.includeSamples = includeSamples;
    }

    List<Fact> collect(Query query) {
        var scope = query.scope();
        boolean driver = query.driver();
        String subject = driver ? "driver_id" : "vehicle_id";
        var params = query.parameters()
            .addValue("tracking", scope.tracking())
            .addValue("care", scope.care())
            .addValue("digital", driver && scope.digital())
            .addValue("efficiency", scope.care() && (!driver || scope.tracking()))
            .addValue("includeSamples", includeSamples);
        String sql = "WITH windows(bucket,start_date,end_date) AS (" + query.windowsSql() + ")"
            + DAILY.formatted(subject, subject, subject) + (driver ? DRIVER : VEHICLE) + RESULT;
        return jdbc.query(sql, params, (rs, row) -> new Fact(rs.getInt("bucket"), rs.getObject("resource_id", UUID.class),
            rs.getString("metric"), rs.getBigDecimal("total"), rs.getBigDecimal("weight"), rs.getBoolean("sample")));
    }
}
