package com.tmsone.platform.control;

import static com.tmsone.platform.control.ControlTowerQueries.*;
import static com.tmsone.platform.control.ControlTowerTypes.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class ControlTowerAlerts {
    private final NamedParameterJdbcTemplate jdbc;

    ControlTowerAlerts(NamedParameterJdbcTemplate jdbc) { this.jdbc=jdbc; }

    List<Alert> alerts(Scope scope) {
        return alerts(scope, null, null);
    }

    List<Alert> operationalEmailAlerts(Scope scope, Set<String> eventTypes, UUID recipientId) {
        return alerts(scope, eventTypes, recipientId);
    }

    private List<Alert> alerts(Scope scope, Set<String> eventTypes, UUID recipientId) {
        return sources(scope,eventTypes).stream()
            .flatMap(source->find(scope,source.kind(),source.group(),source.sql(),recipientId).stream())
            .sorted(Comparator.comparingInt((Alert alert)->priority(alert.severity()))
                .thenComparing(Alert::happenedAt,Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(Alert::reference))
            .toList();
    }

    record Source(String kind,String group,String sql) { }

    static List<Source> sources(Scope scope,Set<String> eventTypes) {
        var alerts=new ArrayList<Source>();
        if (scope.can("transport.view")) {
            if (included(eventTypes, "DELAYED_TRIP")) alerts.add(new Source("DELAYED_TRIP","OPERATIONS","""
                SELECT t.id AS entity_id,t.id AS trip_id,t.reference,v.code AS subject,t.status,
                    coalesce(promise.promised,appointment.planned_delivery) AS happened_at,
                    CASE WHEN coalesce(promise.promised,appointment.planned_delivery) IS NOT NULL
                        THEN %s ELSE NULL::bigint END AS quantity,
                    CASE WHEN %s>=60 AND coalesce(promise.promised,appointment.planned_delivery) IS NOT NULL
                        THEN 'CRITICAL' ELSE 'HIGH' END AS severity
                """.formatted(DELAY_MINUTES,DELAY_MINUTES)+TRIP_TIMING+"""
                LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
                WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.status IN
                """+MOVING+" AND "+DELAYED));
            if (eventTypes == null) alerts.add(new Source("UNASSIGNED_PICKUP","OPERATIONS","""
                SELECT o.id AS entity_id,o.trip_id,o.reference,o.pickup_location AS subject,o.status,o.pickup_at AS happened_at,
                    NULL::bigint AS quantity,
                    CASE WHEN o.pickup_at<:now THEN 'HIGH' ELSE 'MEDIUM' END AS severity
                """+ORDER_QUEUE+UNASSIGNED+" AND o.pickup_at<=:now + interval '1 day'"));
            if (included(eventTypes, "MISSING_POD")) alerts.add(new Source("MISSING_POD","OPERATIONS","""
                SELECT o.id AS entity_id,o.trip_id,o.reference,o.delivery_location AS subject,o.status,
                    coalesce(p.delivered_at,o.delivery_at) AS happened_at,NULL::bigint AS quantity,'HIGH' AS severity
                """+MISSING_PROOF));
        }
        if (scope.can("fleet.view") && included(eventTypes, "COMPLIANCE_DUE")) {
            alerts.add(new Source("COMPLIANCE_DUE","FLEET","""
                SELECT c.id AS entity_id,NULL::uuid AS trip_id,c.reference,
                    v.code || ' · ' || c.requirement AS subject,c.status,
                    coalesce(CASE WHEN c.status='VALID' THEN c.valid_until END,c.due_date)::timestamp AS happened_at,
                    NULL::bigint AS quantity,
                    CASE WHEN c.blocking AND coalesce(CASE WHEN c.status='VALID' THEN c.valid_until END,c.due_date)<:today
                        THEN 'CRITICAL' ELSE 'HIGH' END AS severity
                FROM fleet_compliance_records c JOIN transport_resources v
                    ON (v.tenant_id,v.branch_id,v.id)=(c.tenant_id,c.branch_id,c.resource_id)
                WHERE c.tenant_id=:tenant AND c.branch_id=:branch AND c.status<>'RESOLVED'
                  AND coalesce(CASE WHEN c.status='VALID' THEN c.valid_until END,c.due_date)<=cast(:today AS date)+14
                """));
        }
        if (eventTypes == null && scope.can("fleet_care.view")) {
            alerts.add(new Source("WORKSHOP_BLOCK","FLEET","""
                SELECT w.id AS entity_id,w.trip_id,w.code AS reference,v.code AS subject,w.status,w.opened_at AS happened_at,
                    NULL::bigint AS quantity,CASE WHEN w.priority='URGENT' THEN 'CRITICAL' ELSE 'HIGH' END AS severity
                FROM fleet_work_orders w JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(w.tenant_id,w.branch_id,w.vehicle_id)
                WHERE w.tenant_id=:tenant AND w.branch_id=:branch AND w.blocks_dispatch AND w.status IN
                """+ACTIVE_WORK));
            alerts.add(new Source("SERVICE_DUE","FLEET","""
                SELECT s.id AS entity_id,NULL::uuid AS trip_id,s.code AS reference,v.code AS subject,s.status,
                    s.due_date::timestamp AS happened_at,
                    CASE WHEN s.due_odometer_km IS NOT NULL AND v.odometer_km IS NOT NULL
                        THEN s.due_odometer_km-v.odometer_km END AS quantity,
                    CASE WHEN s.due_date<:today OR s.due_odometer_km<=v.odometer_km THEN 'HIGH' ELSE 'MEDIUM' END AS severity
                FROM fleet_service_schedules s JOIN transport_resources v
                    ON (v.tenant_id,v.branch_id,v.id)=(s.tenant_id,s.branch_id,s.vehicle_id)
                WHERE s.tenant_id=:tenant AND s.branch_id=:branch AND s.status='SCHEDULED'
                  AND (s.due_date<=cast(:today AS date)+7 OR s.due_odometer_km-v.odometer_km<=500)
                """));
            alerts.add(new Source("FUEL_REVIEW","FLEET","""
                SELECT f.id AS entity_id,f.trip_id,coalesce(f.receipt_reference,v.code) AS reference,v.code AS subject,
                    f.review_state AS status,f.filled_at AT TIME ZONE :timezone AS happened_at,
                    NULL::bigint AS quantity,'MEDIUM' AS severity
                FROM fleet_fuel_fills f JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(f.tenant_id,f.branch_id,f.vehicle_id)
                WHERE f.tenant_id=:tenant AND f.branch_id=:branch AND f.review_state='INVESTIGATE'
                """));
        }
        if (eventTypes == null && scope.can("finance.view")) {
            alerts.add(new Source("AWAITING_INVOICE","COMMERCIAL","""
                SELECT o.id AS entity_id,o.trip_id,o.reference,NULL::varchar AS subject,o.status,p.delivered_at AS happened_at,
                    NULL::bigint AS quantity,'MEDIUM' AS severity
                FROM transport_orders o JOIN transport_pods p
                    ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(o.tenant_id,o.branch_id,o.trip_id,o.id)
                WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.status IN ('DELIVERED','CLOSED')
                    AND (p.signature IN ('RECEIVER_SIGNED','DIGITAL_CONFIRMATION') OR p.file_name IS NOT NULL)
                    AND NOT EXISTS(
                        SELECT 1 FROM commercial_invoice_orders a JOIN commercial_invoices i
                            ON (i.tenant_id,i.branch_id,i.id)=(a.tenant_id,a.branch_id,a.invoice_id)
                        WHERE (a.tenant_id,a.branch_id,a.order_id)=(o.tenant_id,o.branch_id,o.id)
                          AND a.active AND i.status='ISSUED'
                    )
                """));
        }
        if (eventTypes == null && scope.can("digital.view")) {
            alerts.add(new Source("DRIVER_INCIDENT","OPERATIONS","""
                SELECT e.id AS entity_id,e.trip_id,t.reference,e.location AS subject,e.status,e.occurred_at AS happened_at,
                    NULL::bigint AS quantity,CASE WHEN e.severity='CRITICAL' THEN 'CRITICAL' ELSE 'HIGH' END AS severity
                FROM digital_driver_incidents e JOIN transport_trips t
                    ON (t.tenant_id,t.branch_id,t.id)=(e.tenant_id,e.branch_id,e.trip_id)
                WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.status='OPEN'
                """));
        }
        return alerts;
    }

    private static boolean included(Set<String> eventTypes, String kind) {
        return eventTypes == null || eventTypes.contains(kind);
    }

    private List<Alert> find(Scope scope, String kind, String group, String sql, UUID recipientId) {
        var parameters = scope.sql();
        String retryable = recipientId == null ? "" : """
            WHERE NOT EXISTS (
                SELECT 1 FROM operational_email_deliveries d
                WHERE d.tenant_id=:tenant AND d.branch_id=:branch AND d.recipient_user_id=:recipient
                  AND d.event_type=:eventType AND d.entity_id=s.entity_id
                  AND d.event_version=COALESCE(to_char(s.happened_at,'YYYY-MM-DD"T"HH24:MI:SS.US'),'')
                  AND (d.sent_at IS NOT NULL OR d.next_attempt_at>now() OR d.attempts>=8)
            )
            """;
        if (recipientId != null) parameters.addValue("recipient", recipientId).addValue("eventType", kind);
        String count = recipientId == null ? "count(*) OVER ()" : "0::bigint";
        return jdbc.query("SELECT s.*,"+count+" AS total FROM ("+sql+"""
            ) s
            """+retryable+"""
            ORDER BY CASE s.severity WHEN 'CRITICAL' THEN 0 WHEN 'HIGH' THEN 1 ELSE 2 END,
                s.happened_at NULLS LAST,s.reference LIMIT 25
            """,parameters,(rs,n)->new Alert(kind,group,rs.getString("severity"),
                rs.getObject("entity_id",UUID.class),rs.getObject("trip_id",UUID.class),rs.getString("reference"),
                rs.getString("subject"),rs.getString("status"),rs.getObject("happened_at",LocalDateTime.class),
                rs.getObject("quantity",Long.class),rs.getLong("total")));
    }

    private static int priority(String severity) {
        return switch(severity) { case "CRITICAL" -> 0; case "HIGH" -> 1; default -> 2; };
    }
}
