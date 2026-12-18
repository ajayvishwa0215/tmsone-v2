package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportCatalog.clean;
import static com.tmsone.platform.transport.TransportCatalog.conflict;
import static com.tmsone.platform.transport.TransportCatalog.invalid;
import static com.tmsone.platform.transport.TransportStore.*;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class MultimodalShipments {
    private static final Set<String> ROAD_ACTIVE = Set.of("DISPATCHED", "IN_TRANSIT", "DELAYED");
    private static final String SHIPMENT = """
        SELECT m.order_id,m.mode,m.origin_terminal,m.destination_terminal,m.operator_name,m.booking_reference,
            m.service_reference,m.equipment_reference,m.planned_departure_at,m.planned_arrival_at,
            m.inbound_trip_id,m.outbound_trip_id,o.reference AS shipment_reference,
            i.reference AS inbound_trip_reference,i.status AS inbound_trip_status,
            t.reference AS outbound_trip_reference,t.status AS outbound_trip_status,
            EXISTS (SELECT 1 FROM transport_pods p WHERE (p.tenant_id,p.branch_id,p.order_id,p.trip_id)
                =(o.tenant_id,o.branch_id,o.id,o.trip_id)) AS delivered
        FROM transport_multimodal_shipments m
        JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.id)=(m.tenant_id,m.branch_id,m.order_id)
        JOIN transport_trips i ON (i.tenant_id,i.branch_id,i.id)=(m.tenant_id,m.branch_id,m.inbound_trip_id)
        LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(m.tenant_id,m.branch_id,m.outbound_trip_id)
        WHERE m.tenant_id=? AND m.branch_id=? AND m.order_id=?
        """;
    private static final String MILESTONES = """
        SELECT action,evidence_reference,notes,occurred_at,planned_dispatch_at,recorded_by
        FROM transport_multimodal_milestones WHERE tenant_id=? AND branch_id=? AND order_id=?
        """;
    private final JdbcTemplate jdbc;
    private final TransportStore store;

    MultimodalShipments(JdbcTemplate jdbc, TransportStore store) {
        this.jdbc = jdbc;
        this.store = store;
    }

    public enum Mode { RAIL, WATER }

    public enum Action {
        HANDOFF_TO_MAIN("PLANNED", "AT_ORIGIN_TERMINAL"), DEPART_MAIN("AT_ORIGIN_TERMINAL", "IN_TRANSIT"),
        ARRIVE_MAIN("IN_TRANSIT", "AT_DESTINATION_TERMINAL"), HANDOFF_TO_ROAD("AT_DESTINATION_TERMINAL", "ONWARD_ROAD");

        final String prior;
        final String result;

        Action(String prior, String result) {
            this.prior = prior;
            this.result = result;
        }
    }

    public record Plan(@NotNull Mode mode, @NotBlank @Size(max = 240) String originTerminal,
        @NotBlank @Size(max = 240) String destinationTerminal, @NotBlank @Size(max = 180) String operatorName,
        @NotBlank @Size(max = 120) String bookingReference, @NotBlank @Size(max = 120) String serviceReference,
        @Size(max = 120) String equipmentReference, @NotNull LocalDateTime plannedDepartureAt,
        @NotNull LocalDateTime plannedArrivalAt) { }

    public record Milestone(@NotNull Action action, @NotNull UUID requestKey,
        @NotBlank @Size(max = 120) String evidenceReference, @Size(max = 2000) String notes,
        LocalDateTime occurredAt, LocalDateTime plannedDispatchAt) { }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> get(TransportScope scope, UUID orderId) {
        store.order(scope, orderId);
        return view(scope, orderId);
    }

    Map<String, Object> view(TransportScope scope, UUID orderId) {
        var shipment = store.first(scope, SHIPMENT, orderId);
        if (shipment == null) return null;
        var events = store.rows(scope, MILESTONES + """
            ORDER BY CASE action WHEN 'HANDOFF_TO_MAIN' THEN 1 WHEN 'DEPART_MAIN' THEN 2
                WHEN 'ARRIVE_MAIN' THEN 3 ELSE 4 END
            """, orderId);
        String status = events.isEmpty() ? "PLANNED" : Action.valueOf(string(events.getLast(), "action")).result;
        boolean delivered = Boolean.TRUE.equals(shipment.remove("delivered"));
        shipment.put("status", delivered ? "COMPLETE" : status);
        shipment.put("events", events);
        boolean ready = "PLANNED".equals(status) && ROAD_ACTIVE.contains(shipment.get("inboundTripStatus")) &&
            roadReceiptAt(scope, uuid(shipment, "inboundTripId"), string(shipment, "originTerminal")) != null;
        shipment.put("mayHandoffToMain", ready);
        return shipment;
    }

    @SuppressWarnings("unchecked")
    boolean mayStart(Map<String, Object> order, Map<String, Object> trip) {
        if (trip == null || !"DRAFT".equals(trip.get("status")) || trip.get("loadId") != null
                || trip.get("incomingHandoff") != null || !List.of(order.get("id")).equals(trip.get("orderIds"))) return false;
        var stops = (List<Map<String, Object>>) trip.get("stops");
        return stops.size() == 2 && TransportPlanning.isStop(stops.getFirst(), "PICKUP", string(order, "pickupLocation"))
            && TransportPlanning.isStop(stops.getLast(), "DELIVERY", string(order, "deliveryLocation"));
    }

    boolean inbound(TransportScope scope, UUID tripId, UUID orderId) {
        return store.first(scope, """
            SELECT 1 AS present FROM transport_multimodal_shipments
            WHERE tenant_id=? AND branch_id=? AND inbound_trip_id=? AND order_id=?
            """, tripId, orderId) != null;
    }

    @Transactional
    public Map<String, Object> start(TransportScope scope, UUID orderId, Plan input) {
        store.lockBranch(scope);
        var order = store.order(scope, orderId);
        String origin = input.originTerminal().strip();
        String destination = input.destinationTerminal().strip();
        LocalDateTime departure = seconds(input.plannedDepartureAt());
        LocalDateTime arrival = seconds(input.plannedArrivalAt());
        if (origin.equalsIgnoreCase(destination) || origin.equalsIgnoreCase(string(order, "pickupLocation"))
                || origin.equalsIgnoreCase(string(order, "deliveryLocation"))
                || destination.equalsIgnoreCase(string(order, "pickupLocation"))
                || destination.equalsIgnoreCase(string(order, "deliveryLocation"))) {
            throw invalid("Choose two distinct terminals between the original pickup and final delivery sites");
        }
        if (!arrival.isAfter(departure)) throw invalid("Main-leg arrival must follow its departure");
        var existing = view(scope, orderId);
        if (existing != null) {
            var proposed = new LinkedHashMap<String, Object>();
            proposed.put("mode", input.mode().name());
            proposed.put("originTerminal", origin);
            proposed.put("destinationTerminal", destination);
            proposed.put("operatorName", input.operatorName().strip());
            proposed.put("bookingReference", input.bookingReference().strip());
            proposed.put("serviceReference", input.serviceReference().strip());
            proposed.put("equipmentReference", clean(input.equipmentReference()));
            proposed.put("plannedDepartureAt", departure);
            proposed.put("plannedArrivalAt", arrival);
            if (existing.entrySet().containsAll(proposed.entrySet())) return existing;
            throw conflict("This order already has a multimodal shipment plan");
        }
        UUID tripId = uuid(order, "tripId");
        if (tripId == null || !mayStart(order, store.trip(scope, tripId))) {
            throw conflict("Create a draft road trip with this order, two stops and no separate load first");
        }
        var stops = store.stops(scope, tripId);
        jdbc.update("""
            INSERT INTO transport_multimodal_shipments(tenant_id,branch_id,order_id,inbound_trip_id,mode,
                origin_terminal,destination_terminal,operator_name,booking_reference,service_reference,equipment_reference,
                planned_departure_at,planned_arrival_at,created_by)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """, scope.tenantId(), scope.branchId(), orderId, tripId, input.mode().name(), origin, destination,
            input.operatorName().strip(), input.bookingReference().strip(), input.serviceReference().strip(),
            clean(input.equipmentReference()), departure, arrival, scope.userId());
        jdbc.update("""
            INSERT INTO transport_consignment_legs(tenant_id,branch_id,trip_id,order_id,pickup_location,delivery_location,reason,created_by)
            VALUES (?,?,?,?,?,?,?,?)
            """, scope.tenantId(), scope.branchId(), tripId, orderId, order.get("pickupLocation"), origin,
            input.bookingReference().strip(), scope.userId());
        jdbc.update("""
            UPDATE transport_stops SET location=?,location_id=NULL,location_snapshot=NULL,appointment_at=NULL,contact=NULL,
                instructions=NULL,load_action='HUB_HANDOFF'
            WHERE tenant_id=? AND branch_id=? AND trip_id=? AND id=?
            """, origin, scope.tenantId(), scope.branchId(), tripId, uuid(stops.getLast(), "id"));
        jdbc.update("DELETE FROM transport_routes WHERE tenant_id=? AND branch_id=? AND trip_id=?",
            scope.tenantId(), scope.branchId(), tripId);
        store.audit(scope, "multimodal.planned", "transport_order", orderId);
        return view(scope, orderId);
    }

    @Transactional
    public Map<String, Object> record(TransportScope scope, UUID orderId, Milestone input) {
        store.lockBranch(scope);
        var order = store.order(scope, orderId);
        var shipment = view(scope, orderId);
        if (shipment == null) throw conflict("Plan the multimodal shipment before recording milestones");
        var previous = store.first(scope, MILESTONES + " AND request_key=?", orderId, input.requestKey());
        var requestedAt = seconds(input.occurredAt());
        var planned = seconds(input.plannedDispatchAt());
        String evidence = input.evidenceReference().strip();
        String notes = clean(input.notes());
        if (previous != null) {
            if (!input.action().name().equals(previous.get("action")) || !evidence.equals(previous.get("evidenceReference"))
                    || !Objects.equals(notes, previous.get("notes")) || !Objects.equals(planned, previous.get("plannedDispatchAt"))
                    || (requestedAt != null && !requestedAt.equals(previous.get("occurredAt")))) {
                throw conflict("This milestone request key was already used with different details");
            }
            return shipment;
        }
        if (!input.action().prior.equals(shipment.get("status"))) throw conflict("Record the previous shipment milestone first");
        UUID inboundTripId = uuid(shipment, "inboundTripId");
        if (!inboundTripId.equals(order.get("tripId"))) throw conflict("The original order is assigned to a different trip");
        LocalDateTime now = store.localNow(scope);
        LocalDateTime occurred = requestedAt == null ? now : requestedAt;
        if (occurred.isAfter(now)) throw invalid("Actual shipment milestones cannot be recorded in the future");
        if ((input.action() == Action.HANDOFF_TO_ROAD) != (planned != null)
                || (planned != null && planned.isBefore(occurred.truncatedTo(ChronoUnit.MINUTES)))) {
            throw invalid("An onward road dispatch time at or after handoff is required for the last road leg");
        }
        if (input.action() == Action.HANDOFF_TO_MAIN) {
            var deliveredAt = roadReceiptAt(scope, inboundTripId, string(shipment, "originTerminal"));
            if (!Boolean.TRUE.equals(shipment.get("mayHandoffToMain")) || occurred.isBefore(deliveredAt.truncatedTo(ChronoUnit.MINUTES))) {
                throw conflict("Complete the pickup and origin terminal stops before recording terminal custody");
            }
            jdbc.update("UPDATE transport_trips SET status='CLOSED',updated_at=now() WHERE tenant_id=? AND branch_id=? AND id=?",
                scope.tenantId(), scope.branchId(), inboundTripId);
            jdbc.update("UPDATE transport_orders SET status='IN_TRANSIT',updated_at=now() WHERE tenant_id=? AND branch_id=? AND id=?",
                scope.tenantId(), scope.branchId(), orderId);
            store.event(scope, inboundTripId, null, "MULTIMODAL_TERMINAL_HANDOFF", evidence, occurred, null);
        } else {
            @SuppressWarnings("unchecked")
            var events = (List<Map<String, Object>>) shipment.get("events");
            if (occurred.isBefore(timestamp(events.getLast(), "occurredAt").truncatedTo(ChronoUnit.MINUTES))) {
                throw invalid("A shipment milestone cannot precede the previous milestone");
            }
            if (input.action() == Action.HANDOFF_TO_ROAD) {
                createOnwardRoadTrip(scope, order, shipment, input, occurred, planned, evidence, notes);
            }
        }
        jdbc.update("""
            INSERT INTO transport_multimodal_milestones(tenant_id,branch_id,order_id,request_key,action,evidence_reference,
                notes,occurred_at,planned_dispatch_at,recorded_by) VALUES (?,?,?,?,?,?,?,?,?,?)
            """, scope.tenantId(), scope.branchId(), orderId, input.requestKey(), input.action().name(), evidence, notes,
            occurred, planned, scope.userId());
        store.audit(scope, "multimodal." + input.action().name().toLowerCase(java.util.Locale.ROOT), "transport_order", orderId);
        return view(scope, orderId);
    }

    private void createOnwardRoadTrip(TransportScope scope, Map<String, Object> order, Map<String, Object> shipment,
            Milestone input, LocalDateTime occurred, LocalDateTime planned, String evidence, String notes) {
        UUID orderId = uuid(order, "id");
        UUID inboundTripId = uuid(shipment, "inboundTripId");
        String pickup = string(shipment, "destinationTerminal");
        String delivery = string(order, "deliveryLocation");
        var quantity = amount(order, "quantity");
        String reason = notes == null ? evidence : notes;
        UUID trip = jdbc.queryForObject("""
            INSERT INTO transport_trips(tenant_id,branch_id,status,cargo_description,quantity,unit,weight_tonnes,equipment,
                rate,planned_dispatch_at,purpose,notes)
            VALUES (?,?,'DRAFT',?,?,?,?,?,0,?,'PICKUP_DELIVERY',?) RETURNING id
            """, UUID.class, scope.tenantId(), scope.branchId(), order.get("cargoDescription"), quantity, order.get("unit"),
            amount(order, "weightTonnes"), order.get("equipment"), planned, reason);
        jdbc.update("INSERT INTO transport_trip_orders (tenant_id,branch_id,trip_id,order_id) VALUES (?,?,?,?)",
            scope.tenantId(), scope.branchId(), trip, orderId);
        jdbc.update("""
            INSERT INTO transport_stops(tenant_id,branch_id,trip_id,sequence,type,location,quantity)
            VALUES (?,?,?,1,'PICKUP',?,?),(?,?,?,2,'DELIVERY',?,?)
            """, scope.tenantId(), scope.branchId(), trip, pickup, quantity, scope.tenantId(), scope.branchId(), trip, delivery, quantity);
        jdbc.update("""
            INSERT INTO transport_order_handoffs(tenant_id,branch_id,order_id,source_trip_id,target_trip_id,request_key,
                sequence,kind,quantity,pickup_location,delivery_location,reason,planned_dispatch_at,created_by)
            VALUES (?,?,?,?,?,?,1,'LAST_MILE',?,?,?,?,?,?)
            """, scope.tenantId(), scope.branchId(), orderId, inboundTripId, trip, input.requestKey(), quantity, pickup,
            delivery, reason, planned, scope.userId());
        jdbc.update("""
            UPDATE transport_orders SET original_trip_id=coalesce(original_trip_id,trip_id),trip_id=?,
                status='PLANNED',updated_at=now() WHERE tenant_id=? AND branch_id=? AND id=?
            """, trip, scope.tenantId(), scope.branchId(), orderId);
        jdbc.update("UPDATE transport_multimodal_shipments SET outbound_trip_id=? WHERE tenant_id=? AND branch_id=? AND order_id=?",
            trip, scope.tenantId(), scope.branchId(), orderId);
        store.event(scope, trip, null, "MULTIMODAL_ROAD_HANDOFF", evidence, occurred, null);
        store.audit(scope, "trip.created", "transport_trip", trip);
    }

    private LocalDateTime roadReceiptAt(TransportScope scope, UUID tripId, String terminal) {
        var stops = store.stops(scope, tripId);
        if (stops.size() < 2 || stops.stream().anyMatch(stop -> !"COMPLETED".equals(stop.get("status")))
                || !TransportPlanning.isStop(stops.getLast(), "DELIVERY", terminal)) return null;
        return timestamp(stops.getLast(), "completedAt");
    }

    private static LocalDateTime seconds(LocalDateTime value) {
        return value == null ? null : value.truncatedTo(ChronoUnit.SECONDS);
    }
}
