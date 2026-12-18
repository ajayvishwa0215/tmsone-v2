package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.FleetTrendData.*;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class FleetTrendExecution {
    private static final String EXECUTION_WINDOW = """
        WITH windows(bucket,from_day,through_day) AS (%s), bounds AS (
            SELECT min(from_day) AS from_day,max(through_day)+1 AS until_day FROM windows
        ), delivered AS (
            SELECT t.id AS trip_id,t.vehicle_id,t.driver_id,t.status,first_delivery.occurred_at
            FROM (
                SELECT DISTINCT e.trip_id FROM transport_events e
                CROSS JOIN bounds b
                WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.event_type='DELIVERED'
                    AND e.occurred_at>=b.from_day AND e.occurred_at<b.until_day
            ) candidates
            JOIN transport_trips t ON t.tenant_id=:tenant AND t.branch_id=:branch AND t.id=candidates.trip_id
            CROSS JOIN LATERAL (
                SELECT e.occurred_at FROM transport_events e
                WHERE (e.tenant_id,e.branch_id,e.trip_id)=(t.tenant_id,t.branch_id,t.id) AND e.event_type='DELIVERED'
                ORDER BY e.occurred_at FETCH FIRST 1 ROW ONLY
            ) first_delivery
        )
        """;

    private static final String VEHICLES = """
        , activity AS (
            SELECT w.bucket,d.vehicle_id AS resource_id,'completedTrips' AS key,1 AS total,NULL::integer AS weight
            FROM delivered d JOIN windows w ON d.occurred_at>=w.from_day AND d.occurred_at<w.through_day+1
            WHERE d.status<>'CANCELLED'
            UNION ALL
            SELECT w.bucket,coalesce(first_change.old_vehicle_id,t.vehicle_id),'plannedTrips',1,NULL::integer
            FROM transport_trips t
            JOIN windows w ON t.planned_dispatch_at>=w.from_day AND t.planned_dispatch_at<w.through_day+1
            LEFT JOIN LATERAL (
                SELECT c.old_vehicle_id FROM transport_assignment_changes c
                WHERE (c.tenant_id,c.branch_id,c.trip_id)=(t.tenant_id,t.branch_id,t.id)
                    AND c.old_vehicle_id<>c.new_vehicle_id
                ORDER BY c.created_at,c.id FETCH FIRST 1 ROW ONLY
            ) first_change ON true
            WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.status NOT IN ('DRAFT','CANCELLED')
            UNION ALL
            SELECT w.bucket,coalesce(next_change.old_vehicle_id,t.vehicle_id),'onTimeStopsPercent',
                   CASE WHEN s.arrived_at<=s.appointment_at THEN 100 ELSE 0 END,1
            FROM transport_stops s
            JOIN windows w ON s.arrived_at>=w.from_day AND s.arrived_at<w.through_day+1
            JOIN transport_trips t ON (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id)
            LEFT JOIN LATERAL (
                SELECT c.old_vehicle_id FROM transport_assignment_changes c
                WHERE (c.tenant_id,c.branch_id,c.trip_id)=(t.tenant_id,t.branch_id,t.id)
                    AND c.old_vehicle_id<>c.new_vehicle_id AND c.created_at>(s.arrived_at AT TIME ZONE :zone)
                ORDER BY c.created_at,c.id FETCH FIRST 1 ROW ONLY
            ) next_change ON true
            WHERE s.tenant_id=:tenant AND s.branch_id=:branch AND t.status<>'CANCELLED'
                AND s.type IN ('PICKUP','DELIVERY') AND s.appointment_at IS NOT NULL
                AND (s.arrived_at IS DISTINCT FROM s.completed_at OR EXISTS (
                    SELECT 1 FROM transport_events e
                    WHERE (e.tenant_id,e.branch_id,e.trip_id,e.stop_id)=(s.tenant_id,s.branch_id,s.trip_id,s.id)
                        AND e.event_type='STOP_ARRIVED'
                ))
        )
        """;

    private static final String DRIVERS = """
        , driver_events AS (
            SELECT w.bucket,d.trip_id,d.driver_id,d.occurred_at,'completedTrips' AS key,1 AS total,NULL::integer AS weight
            FROM delivered d JOIN windows w ON d.occurred_at>=w.from_day AND d.occurred_at<w.through_day+1
            UNION ALL
            SELECT w.bucket,s.trip_id,t.driver_id,s.completed_at,'completedStops',1,NULL::integer
            FROM transport_stops s
            JOIN windows w ON s.completed_at>=w.from_day AND s.completed_at<w.through_day+1
            JOIN transport_trips t ON (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id)
            WHERE s.tenant_id=:tenant AND s.branch_id=:branch
            UNION ALL
            SELECT w.bucket,s.trip_id,t.driver_id,a.occurred_at,
                   CASE s.type WHEN 'PICKUP' THEN 'onTimePickup' ELSE 'onTimeDelivery' END,
                   CASE WHEN a.occurred_at<=s.appointment_at THEN 100 ELSE 0 END,1
            FROM transport_stops s
            JOIN transport_trips t ON (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id)
            CROSS JOIN LATERAL (
                SELECT e.occurred_at FROM transport_events e
                WHERE (e.tenant_id,e.branch_id,e.trip_id,e.stop_id)=(s.tenant_id,s.branch_id,s.trip_id,s.id)
                    AND e.event_type='STOP_ARRIVED'
                ORDER BY e.occurred_at FETCH FIRST 1 ROW ONLY
            ) a
            JOIN windows w ON a.occurred_at>=w.from_day AND a.occurred_at<w.through_day+1
                AND (s.arrived_at>=w.from_day OR s.completed_at>=w.from_day)
            WHERE s.tenant_id=:tenant AND s.branch_id=:branch AND s.type IN ('PICKUP','DELIVERY')
                AND s.appointment_at IS NOT NULL
        ), activity AS (
            SELECT e.bucket,coalesce(next_change.old_driver_id,e.driver_id) AS resource_id,e.key,e.total,e.weight
            FROM driver_events e
            LEFT JOIN LATERAL (
                SELECT c.old_driver_id FROM transport_assignment_changes c
                WHERE c.tenant_id=:tenant AND c.branch_id=:branch AND c.trip_id=e.trip_id
                    AND c.created_at>(e.occurred_at AT TIME ZONE :zone)
                ORDER BY c.created_at,c.id FETCH FIRST 1 ROW ONLY
            ) next_change ON true
        )
        """;

    private static final String TOTALS = """
        SELECT a.bucket,a.resource_id,a.key,sum(a.total) AS total,sum(a.weight) AS weight
        FROM activity a
        JOIN transport_resources r ON r.tenant_id=:tenant AND r.branch_id=:branch AND r.id=a.resource_id AND r.kind=:kind
        GROUP BY a.bucket,a.resource_id,a.key
        """;

    private final NamedParameterJdbcTemplate jdbc;

    FleetTrendExecution(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Fact> collect(Query query) {
        if (!query.scope().transport()) return List.of();
        String sql = EXECUTION_WINDOW.formatted(query.windowsSql()) + (query.driver() ? DRIVERS : VEHICLES) + TOTALS;
        return jdbc.query(sql, query.parameters(), (rs, row) -> new Fact(rs.getInt("bucket"),
            rs.getObject("resource_id", UUID.class), rs.getString("key"), rs.getBigDecimal("total"),
            rs.getBigDecimal("weight"), false));
    }
}
