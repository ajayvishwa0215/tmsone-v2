package com.tmsone.platform.control;

import static com.tmsone.platform.control.ControlTowerQueries.ORDER_QUEUE;
import static com.tmsone.platform.control.ControlTowerTypes.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

@Service
class ControlTowerForecast {
    private static final int LOOKBACK_DAYS=28;
    private static final int MIN_OBSERVED_DAYS=7;

    private final NamedParameterJdbcTemplate jdbc;
    private final ControlTowerQueries queries;
    private final ControlTowerAlerts alerts;

    ControlTowerForecast(NamedParameterJdbcTemplate jdbc,ControlTowerQueries queries,ControlTowerAlerts alerts) {
        this.jdbc=jdbc;
        this.queries=queries;
        this.alerts=alerts;
    }

    Forecast plan(Scope scope,int days) {
        List<Demand> history=demand(scope,scope.today().minusDays(LOOKBACK_DAYS),LOOKBACK_DAYS,false);
        long historicalOrders=history.stream().mapToLong(Demand::orders).sum();
        long nonzero=history.stream().filter(day->day.orders()>0).count();
        List<Demand> booked=demand(scope,scope.today(),days,true);
        var observed=queries.one(scope,"""
            SELECT count(*) AS completed_trips,coalesce(sum(c.order_count),0) AS orders
            FROM transport_trips t
            CROSS JOIN LATERAL (
                SELECT max(p.delivered_at) AS delivered_at,count(*) AS order_count
                FROM transport_pods p
                WHERE (p.tenant_id,p.branch_id,p.trip_id)=(t.tenant_id,t.branch_id,t.id)
            ) c
            LEFT JOIN LATERAL (
                SELECT max(e.occurred_at) AS finished_at FROM transport_events e
                WHERE (e.tenant_id,e.branch_id,e.trip_id)=(t.tenant_id,t.branch_id,t.id) AND e.event_type='DELIVERED'
            ) e ON true
            WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.status IN ('DELIVERED','CLOSED')
              AND coalesce(e.finished_at,c.delivered_at)>=(cast(:today AS date)-28)::timestamp
              AND coalesce(e.finished_at,c.delivered_at)<cast(:today AS timestamp) AND c.order_count>0
            """);
        long completed=ControlTowerQueries.number(observed,"completedTrips");
        long completedOrders=ControlTowerQueries.number(observed,"orders");
        BigDecimal rate=completed==0?null:BigDecimal.valueOf(completedOrders).divide(BigDecimal.valueOf(completed),4,RoundingMode.HALF_UP);
        long available=queries.fleet(scope).available();
        long readyDrivers=queries.metrics(scope,false).readyDrivers();
        Integer capacity=rate==null?null:rate.multiply(BigDecimal.valueOf(Math.min(available,readyDrivers)))
            .setScale(0,RoundingMode.FLOOR).intValue();
        List<ForecastPoint> points=booked.stream().map(point->{
            Integer historical=nonzero<MIN_OBSERVED_DAYS?null:(int)Math.round(history.stream()
                .filter(row->row.date().getDayOfWeek()==point.date().getDayOfWeek())
                .mapToLong(Demand::orders).average().orElse(0));
            long projected=Math.max(point.orders(),historical==null ? 0 : historical);
            Integer shortfall=capacity==null?null:(int)Math.max(0,projected-capacity);
            return new ForecastPoint(point.date(),point.orders(),historical,projected,capacity,shortfall);
        }).toList();
        return new Forecast(scope.freshness(),LOOKBACK_DAYS,days,historicalOrders,nonzero,completed,
            rate==null?null:rate.setScale(2,RoundingMode.HALF_UP),available,readyDrivers,points,alerts.alerts(scope),assignments(scope));
    }

    private List<Demand> demand(Scope scope,LocalDate start,int days,boolean booked) {
        String status=booked?"o.status IN ('BOOKED','PLANNED')":"o.status NOT IN ('DRAFT','CANCELLED')";
        return jdbc.query("""
            WITH calendar AS (
                SELECT cast(:from AS date)+n AS day FROM generate_series(0,cast(:days AS integer)-1) g(n)
            ), daily AS (
                SELECT o.pickup_at::date AS day,count(*) AS total FROM transport_orders o
                WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND %s
                    AND o.pickup_at>=cast(:from AS timestamp) AND o.pickup_at<cast(:until AS timestamp)
                GROUP BY 1
            )
            SELECT calendar.day,coalesce(daily.total,0) AS orders
            FROM calendar LEFT JOIN daily ON daily.day=calendar.day ORDER BY calendar.day
            """.formatted(status),scope.sql().addValue("from",start).addValue("until",start.plusDays(days)).addValue("days",days),
            (rs,n)->new Demand(rs.getObject("day",LocalDate.class),rs.getLong("orders")));
    }

    private List<AssignmentHint> assignments(Scope scope) {
        if (!scope.can("fleet.view")) return List.of();
        var candidates=jdbc.query("""
            WITH queue AS (
                SELECT o.id,o.reference,o.pickup_location,o.delivery_location,o.equipment,o.pickup_at,o.priority,
                    o.weight_tonnes,o.quantity,o.unit
            """+ORDER_QUEUE+"""
                AND (t.id IS NULL OR t.vehicle_id IS NULL) AND o.pickup_at<=:now+interval '2 days'
                ORDER BY CASE o.priority WHEN 'CRITICAL' THEN 0 WHEN 'HIGH' THEN 1 ELSE 2 END,o.pickup_at,o.reference LIMIT 20
            )
            SELECT q.id AS order_id,q.reference,q.pickup_location,q.delivery_location,q.equipment,q.pickup_at,
                ready.id AS vehicle_id,ready.code,ready.name
            FROM queue q
            CROSS JOIN LATERAL (
                SELECT v.id,v.code,v.name,v.capacity_tonnes FROM transport_resources v
                JOIN fleet_resource_readiness a ON (a.tenant_id,a.branch_id,a.resource_id)=(v.tenant_id,v.branch_id,v.id)
                WHERE v.tenant_id=:tenant AND v.branch_id=:branch AND v.kind='VEHICLE' AND a.effective_availability='AVAILABLE'
                  AND (q.equipment='ANY' OR v.equipment='ANY' OR q.equipment=v.equipment)
                  AND v.capacity_tonnes>=q.weight_tonnes
                  AND (upper(q.unit)<>'PALLET' OR v.capacity_pallets>=q.quantity)
                  AND NOT EXISTS(
                      SELECT 1 FROM transport_trips t WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.vehicle_id=v.id
                        AND t.status='PLANNED' AND (t.planned_dispatch_at IS NULL OR t.planned_dispatch_at::date=q.pickup_at::date)
                  )
                ORDER BY v.capacity_tonnes,v.code LIMIT 20
            ) ready
            ORDER BY CASE q.priority WHEN 'CRITICAL' THEN 0 WHEN 'HIGH' THEN 1 ELSE 2 END,q.pickup_at,q.reference,ready.capacity_tonnes,ready.code
            """,scope.sql(),(rs,n)->new AssignmentHint(rs.getObject("order_id",UUID.class),rs.getString("reference"),
                rs.getString("pickup_location"),rs.getString("delivery_location"),rs.getString("equipment"),
                rs.getObject("pickup_at",LocalDateTime.class),rs.getObject("vehicle_id",UUID.class),rs.getString("code"),rs.getString("name")));
        var orders=new HashSet<UUID>();
        var vehicles=new HashSet<UUID>();
        var selected=new ArrayList<AssignmentHint>();
        for (var hint:candidates) {
            if (orders.contains(hint.orderId()) || vehicles.contains(hint.vehicleId())) continue;
            orders.add(hint.orderId());
            vehicles.add(hint.vehicleId());
            selected.add(hint);
            if (selected.size()>=10) break;
        }
        return selected;
    }

    private record Demand(LocalDate date,long orders) { }
}
