package com.tmsone.platform.digital;

import com.tmsone.platform.digital.DigitalAccess.Scope;
import com.tmsone.platform.transport.DigitalDriverTransportBridge;
import com.tmsone.platform.transport.TransportInputs.PodInput;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
class DigitalCustomerShipments {
    private static final String SHIPMENTS = """
        SELECT o.id,o.reference,o.customer_id,o.customer_reference,c.name AS customer_name,o.status,
            o.pickup_location,o.delivery_location,o.pickup_at,o.delivery_at,o.cargo_description,
            o.quantity,o.unit,o.weight_tonnes,o.equipment,o.service_type,t.reference AS trip_reference,
            CASE WHEN p.delivered_at IS NULL THEN
                coalesce(CASE WHEN e.delivery_sites=1 AND e.has_destination THEN t.latest_eta END,e.eta,o.delivery_at)
            END AS latest_eta,
            p.delivered_at,p.condition AS pod_condition,p.signature AS pod_signature,p.file_name,
            p.id IS NOT NULL AS has_pod
        FROM transport_orders o
        JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.customer_id)
        LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(o.tenant_id,o.branch_id,o.trip_id)
            AND t.status <> 'DRAFT'
        LEFT JOIN transport_pods p
            ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(o.tenant_id,o.branch_id,t.id,o.id)
        LEFT JOIN LATERAL (
            SELECT max(s.appointment_at) FILTER (WHERE lower(btrim(s.location))=lower(btrim(o.delivery_location))) AS eta,
                count(DISTINCT lower(btrim(s.location))) AS delivery_sites,
                bool_or(lower(btrim(s.location))=lower(btrim(o.delivery_location))) AS has_destination
            FROM transport_stops s
            WHERE (s.tenant_id,s.branch_id,s.trip_id)=(o.tenant_id,o.branch_id,t.id)
                AND s.type='DELIVERY'
        ) e ON true
        WHERE o.tenant_id=:tenant AND o.branch_id=:branch
            AND (:internal OR o.customer_id=CAST(:subject AS uuid))
            AND o.status <> 'DRAFT'
        """;

    private final DigitalCustomerStore db;
    private final DigitalDriverTransportBridge transport;
    private final DigitalEvents events;

    DigitalCustomerShipments(DigitalCustomerStore db, DigitalDriverTransportBridge transport, DigitalEvents events) {
        this.db = db;
        this.transport = transport;
        this.events = events;
    }

    List<Map<String, Object>> list(Scope scope) {
        return db.rows(scope, SHIPMENTS + " ORDER BY o.pickup_at DESC,o.id LIMIT 500");
    }

    Map<String, Object> get(Scope scope, UUID id) {
        return db.one(scope, SHIPMENTS + " AND o.id=:id", "Shipment", "id", id);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> detail(Scope scope, UUID id) {
        var order = get(scope, id);
        var pod = db.rows(scope, """
            SELECT p.receiver,p.delivered_at,p.condition,p.signature,p.delivered_quantity,p.reference,p.file_name
            FROM transport_orders o JOIN transport_pods p
                ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(o.tenant_id,o.branch_id,o.trip_id,o.id)
            WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.id=:id
                AND (:internal OR o.customer_id=CAST(:subject AS uuid))
            """, "id", id);
        var milestones = db.rows(scope, """
            WITH order_scope AS (
                SELECT o.*,b.timezone FROM transport_orders o JOIN branches b
                    ON (b.tenant_id,b.id)=(o.tenant_id,o.branch_id)
                WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.id=:id
                    AND (:internal OR o.customer_id=CAST(:subject AS uuid))
            )
            SELECT milestone,milestone_at,location FROM (
                SELECT 'ORDER_BOOKED' AS milestone,(o.created_at AT TIME ZONE o.timezone) AS milestone_at,NULL AS location
                FROM order_scope o
                UNION ALL
                SELECT e.event_type,e.occurred_at,NULL
                FROM order_scope o JOIN transport_events e
                    ON (e.tenant_id,e.branch_id,e.trip_id)=(o.tenant_id,o.branch_id,o.trip_id)
                WHERE e.stop_id IS NULL AND e.event_type IN ('DISPATCHED','DEPARTED','DELAY')
                UNION ALL
                SELECT ('STOP_' || s.type),s.completed_at,s.location
                FROM order_scope o JOIN transport_stops s
                    ON (s.tenant_id,s.branch_id,s.trip_id)=(o.tenant_id,o.branch_id,o.trip_id)
                WHERE s.completed_at IS NOT NULL AND (
                    (s.type='PICKUP' AND lower(btrim(s.location))=lower(btrim(o.pickup_location)))
                    OR (s.type='DELIVERY' AND lower(btrim(s.location))=lower(btrim(o.delivery_location))))
                UNION ALL
                SELECT 'POD_RECORDED',p.delivered_at,o.delivery_location
                FROM order_scope o JOIN transport_pods p
                    ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(o.tenant_id,o.branch_id,o.trip_id,o.id)
            ) milestones ORDER BY milestone_at,milestone
            """, "id", id);
        return Map.of("shipment", order, "milestones", milestones, "pod", pod.isEmpty() ? Map.of() : pod.getFirst());
    }

    Attachment attachment(Scope scope, UUID id) {
        return db.attachment(scope, id);
    }

    @Transactional
    public Map<String, Object> recordProof(Scope scope, UUID orderId, PodInput request, MultipartFile file) {
        UUID tripId = (UUID) db.one(scope, """
            SELECT trip_id FROM transport_orders
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id AND trip_id IS NOT NULL
            """, "Shipment assigned to a trip", "id", orderId).get("tripId");
        if (transport.recordPod(scope.tenant(), scope.branch(), scope.actor(), tripId, orderId, request, file)) {
            events.record(scope, "digital.customer.shipment.proof_recorded", "transport_order", orderId);
        }
        return detail(scope, orderId);
    }

    record Attachment(String name, String type, byte[] bytes) { }
}
