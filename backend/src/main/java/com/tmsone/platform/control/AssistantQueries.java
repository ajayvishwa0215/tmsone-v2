package com.tmsone.platform.control;

import com.tmsone.platform.control.ControlTowerTypes.Scope;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class AssistantQueries {
    private static final String TRACKING = """
        WITH matches AS (
            SELECT o.id AS order_id,o.trip_id
            FROM transport_orders o
            WHERE o.tenant_id=:tenant AND o.branch_id=:branch
                AND (upper(o.reference)=upper(:reference) OR upper(btrim(o.customer_reference))=upper(:reference))
            UNION
            SELECT link.order_id,t.id
            FROM transport_trips t
            LEFT JOIN transport_trip_orders link
              ON (link.tenant_id,link.branch_id,link.trip_id)=(t.tenant_id,t.branch_id,t.id)
            WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND upper(t.reference)=upper(:reference)
        )
        SELECT k.order_id,o.reference AS order_ref,o.customer_reference,c.name AS customer,
            k.trip_id,t.reference AS trip_ref,coalesce(o.status,t.status) AS status,t.status AS trip_status,
            o.pickup_location AS origin,o.delivery_location AS destination,
            CASE WHEN coalesce(o.status,t.status) IN ('DISPATCHED','IN_TRANSIT','DELAYED') THEN t.latest_eta END AS eta,
            CASE WHEN o.status IN ('DELIVERED','CLOSED') AND p.delivered_at IS NOT NULL
                THEN o.delivery_location ELSE last_stop.location END AS last_location,
            greatest(latest.occurred_at,last_stop.happened,p.delivered_at) AS milestone_at,
            coalesce(greatest(latest.occurred_at,last_stop.happened,p.delivered_at),
                greatest(o.updated_at,t.updated_at) AT TIME ZONE :timezone) AS last_update_at,
            gps.observed_at AS position_at,gps.latitude,gps.longitude,
            gps.observed_at<:staleBefore AS position_stale,count(*) OVER () AS total
        FROM matches k
        LEFT JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.id)=(:tenant,:branch,k.order_id)
        LEFT JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.customer_id)
        LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(:tenant,:branch,k.trip_id)
        LEFT JOIN transport_pods p ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(:tenant,:branch,k.trip_id,k.order_id)
            AND p.delivered_at<=:now
        LEFT JOIN LATERAL (
            SELECT max(e.occurred_at) AS occurred_at,
                max(e.occurred_at) FILTER (WHERE e.event_type='DISPATCHED') AS dispatched_at
            FROM transport_events e
            WHERE (e.tenant_id,e.branch_id,e.trip_id)=(t.tenant_id,t.branch_id,t.id) AND e.occurred_at<=:now
        ) latest ON true
        LEFT JOIN LATERAL (
            SELECT s.location,coalesce(s.completed_at,s.arrived_at) AS happened
            FROM transport_stops s
            WHERE (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id)
              AND coalesce(s.completed_at,s.arrived_at)<=:now
            ORDER BY happened DESC,s.sequence DESC LIMIT 1
        ) last_stop ON true
        LEFT JOIN integration_gps_vehicle_positions gps
          ON (gps.tenant_id,gps.branch_id,gps.vehicle_id)=(t.tenant_id,t.branch_id,t.vehicle_id)
            AND latest.dispatched_at IS NOT NULL
            AND gps.observed_at>=greatest(:positionSince,latest.dispatched_at AT TIME ZONE :timezone)
            AND gps.observed_at<=:asOf AND t.status IN ('DISPATCHED','IN_TRANSIT','DELAYED')
            AND (o.id IS NULL OR (o.status IN ('DISPATCHED','IN_TRANSIT','DELAYED') AND o.trip_id=t.id))
        ORDER BY o.reference NULLS LAST,t.reference,k.order_id,k.trip_id
        LIMIT :limit
        """;

    private static final String LATE = """
        WITH running AS (
            SELECT o.id AS order_id,o.reference AS order_ref,t.id AS trip_id,t.reference AS trip_ref,c.name AS customer,
                o.pickup_location AS origin,o.delivery_location AS destination,o.status,
                coalesce(o.delivery_at,destination.appointment_at) AS scheduled_at,
                CASE WHEN destination.sequence=last_delivery.sequence OR (last_delivery.sequence IS NULL
                    AND NOT EXISTS (
                        SELECT 1 FROM transport_orders other
                        WHERE (other.tenant_id,other.branch_id,other.trip_id)=(t.tenant_id,t.branch_id,t.id)
                          AND other.id<>o.id
                    )) THEN t.latest_eta END AS eta
            FROM transport_orders o
            JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(o.tenant_id,o.branch_id,o.trip_id)
            JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.customer_id)
            LEFT JOIN LATERAL (
                SELECT s.sequence,s.appointment_at,s.completed_at FROM transport_stops s
                WHERE (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id)
                  AND s.type='DELIVERY' AND lower(btrim(s.location))=lower(btrim(o.delivery_location))
                ORDER BY s.sequence DESC LIMIT 1
            ) destination ON true
            LEFT JOIN LATERAL (
                SELECT max(s.sequence) AS sequence FROM transport_stops s
                WHERE (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id) AND s.type='DELIVERY'
            ) last_delivery ON true
            WHERE o.tenant_id=:tenant AND o.branch_id=:branch
              AND o.status IN ('DISPATCHED','IN_TRANSIT','DELAYED')
              AND t.status IN ('DISPATCHED','IN_TRANSIT','DELAYED')
              AND (destination.completed_at IS NULL OR destination.completed_at>:now)
        )
        SELECT running.*,ceil(extract(epoch FROM greatest(:now,eta)-scheduled_at)/60)::bigint AS delay_minutes,
            CASE WHEN eta>:now THEN 'ETA' ELSE 'OVERDUE' END AS delay_basis,count(*) OVER () AS total
        FROM running
        WHERE greatest(:now,eta)>scheduled_at+interval '30 minutes'
          AND (cast(:orderId AS uuid) IS NULL OR order_id=:orderId)
          AND (cast(:delayReference AS text) IS NULL OR upper(order_ref)=upper(:delayReference)
                OR upper(trip_ref)=upper(:delayReference))
        ORDER BY delay_minutes DESC,scheduled_at,order_ref,order_id
        LIMIT :limit
        """;

    private static final String UNBILLED = """
        SELECT o.id AS order_id,o.reference AS order_ref,t.id AS trip_id,t.reference AS trip_ref,c.name AS customer,
            o.pickup_location AS origin,o.delivery_location AS destination,o.status,
            p.delivered_at AS pod_at,p.reference AS pod_ref,coalesce(i.status,'NONE') AS invoice_state,
            i.reference AS invoice_ref,count(*) OVER () AS total
        FROM transport_orders o
        JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(o.tenant_id,o.branch_id,o.trip_id)
        JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.customer_id)
        JOIN transport_pods p ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(o.tenant_id,o.branch_id,o.trip_id,o.id)
        LEFT JOIN commercial_invoice_orders a
          ON (a.tenant_id,a.branch_id,a.order_id)=(o.tenant_id,o.branch_id,o.id) AND a.active
        LEFT JOIN commercial_invoices i
          ON (i.tenant_id,i.branch_id,i.id)=(a.tenant_id,a.branch_id,a.invoice_id)
            AND i.document_type='INVOICE' AND i.status<>'VOID'
        WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.status IN ('DELIVERED','CLOSED')
          AND p.signature='RECEIVER_SIGNED' AND p.delivered_at>=:start AND p.delivered_at<:end AND p.delivered_at<=:now
          AND i.status IS DISTINCT FROM 'ISSUED'
        ORDER BY p.delivered_at DESC,o.reference,o.id
        LIMIT :limit
        """;

    private final NamedParameterJdbcTemplate jdbc;

    AssistantQueries(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Listing<Tracking> tracking(Scope scope, String reference, int limit) {
        var params = scope.sql().addValue("reference",reference).addValue("limit",limit)
            .addValue("asOf",scope.fetchedAt().atOffset(ZoneOffset.UTC))
            .addValue("positionSince",scope.fetchedAt().minusSeconds(86400).atOffset(ZoneOffset.UTC))
            .addValue("staleBefore",scope.fetchedAt().minusSeconds(300).atOffset(ZoneOffset.UTC));
        return list(TRACKING,params,(rs,index) -> {
            var positionAt = rs.getObject("position_at",OffsetDateTime.class);
            return new Tracking(uuid(rs,"order_id"),rs.getString("order_ref"),uuid(rs,"trip_id"),rs.getString("trip_ref"),
                rs.getString("customer"),rs.getString("origin"),rs.getString("destination"),rs.getString("status"),
                rs.getString("trip_status"),rs.getString("customer_reference"),time(rs,"eta"),
                rs.getString("last_location"),time(rs,"last_update_at"),time(rs,"milestone_at"),
                positionAt,rs.getBigDecimal("latitude"),rs.getBigDecimal("longitude"),rs.getObject("position_stale",Boolean.class));
        });
    }

    Listing<Late> late(Scope scope, int limit) {
        return late(scope,limit,null,null);
    }

    Listing<Late> late(Scope scope, int limit, UUID orderId, String reference) {
        return list(LATE,scope.sql().addValue("limit",limit).addValue("orderId",orderId).addValue("delayReference",reference),(rs,index) ->
            new Late(uuid(rs,"order_id"),rs.getString("order_ref"),uuid(rs,"trip_id"),rs.getString("trip_ref"),
                rs.getString("customer"),rs.getString("origin"),rs.getString("destination"),rs.getString("status"),
                time(rs,"eta"),time(rs,"scheduled_at"),rs.getLong("delay_minutes"),rs.getString("delay_basis")));
    }

    Listing<Unbilled> unbilled(Scope scope, LocalDate from, LocalDate to, int limit) {
        var params = scope.sql().addValue("limit",limit).addValue("start",from.atStartOfDay())
            .addValue("end",to.plusDays(1).atStartOfDay());
        return list(UNBILLED,params,(rs,index) ->
            new Unbilled(uuid(rs,"order_id"),rs.getString("order_ref"),uuid(rs,"trip_id"),rs.getString("trip_ref"),
                rs.getString("customer"),rs.getString("origin"),rs.getString("destination"),rs.getString("status"),
                time(rs,"pod_at"),rs.getString("pod_ref"),rs.getString("invoice_state"),rs.getString("invoice_ref")));
    }

    private <T> Listing<T> list(String sql, MapSqlParameterSource params, RowMapper<T> mapper) {
        return jdbc.query(sql,params,rs -> {
            var rows = new ArrayList<T>();
            long total = 0;
            while (rs.next()) {
                if (rows.isEmpty()) total = rs.getLong("total");
                rows.add(mapper.mapRow(rs,rows.size()));
            }
            return new Listing<>(total,List.copyOf(rows));
        });
    }

    private static UUID uuid(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column,UUID.class);
    }

    private static LocalDateTime time(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column,LocalDateTime.class);
    }

    record Listing<T>(long total, List<T> rows) { }
    record Tracking(UUID orderId, String orderRef, UUID tripId, String tripRef, String customer, String origin,
                    String destination, String status, String tripStatus, String customerRef, LocalDateTime eta,
                    String lastLocation, LocalDateTime lastUpdateAt, LocalDateTime milestoneAt, OffsetDateTime positionAt,
                    BigDecimal latitude, BigDecimal longitude, Boolean positionStale) { }
    record Late(UUID orderId, String orderRef, UUID tripId, String tripRef, String customer, String origin,
                String destination, String status, LocalDateTime eta, LocalDateTime scheduledAt,
                long delayMinutes, String delayBasis) { }
    record Unbilled(UUID orderId, String orderRef, UUID tripId, String tripRef, String customer, String origin,
                    String destination, String status, LocalDateTime podAt, String podRef, String invoiceState,
                    String invoiceRef) { }
}
