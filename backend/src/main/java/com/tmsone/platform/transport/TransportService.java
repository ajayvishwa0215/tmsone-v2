package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportCatalog.*;
import static com.tmsone.platform.transport.TransportInputs.*;
import static com.tmsone.platform.transport.TransportStore.*;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
class TransportService {
    private static final Set<String> EN_ROUTE = Set.of("DISPATCHED", "IN_TRANSIT", "DELAYED");
    private static final Set<String> EVENT_TYPES = Set.of(
        "NOTE","ETA","DELAY","ARRIVAL","DEPARTURE","LOAD","UNLOAD","SEAL","WEIGHBRIDGE","RESUME"
    );
    private static final int MAX_FILE_BYTES = 8 * 1024 * 1024;
    private final JdbcTemplate jdbc;
    private final TransportStore store;
    private final TransportPlanning planning;
    private final DispatchPolicyService dispatchPolicies;
    private final TransportMasterDefaults masters;
    private final BorderCheckpoints borders;
    private final MultimodalShipments multimodal;

    TransportService(JdbcTemplate jdbc, TransportStore store, TransportPlanning planning, DispatchPolicyService dispatchPolicies,
                     com.tmsone.platform.master.MasterCatalog masters, BorderCheckpoints borders, MultimodalShipments multimodal) {
        this.jdbc = jdbc;
        this.store = store;
        this.planning = planning;
        this.dispatchPolicies = dispatchPolicies;
        this.masters = new TransportMasterDefaults(masters);
        this.borders = borders;
        this.multimodal = multimodal;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> tracking(TransportScope scope, UUID orderId) {
        Map<String, Object> order = store.order(scope, orderId);
        UUID tripId = uuid(order, "tripId");
        Map<String, Object> result = new LinkedHashMap<>();
        var trip = tripId == null ? null : store.trip(scope, tripId);
        result.put("order", order);
        result.put("trip", trip);
        var pod = tripId == null ? null : store.pod(scope, tripId, orderId);
        result.put("pod", pod);
        BigDecimal partial = amount(store.deliveryProgress(scope, orderId), "partialQuantity");
        result.put("partialDeliveries", store.partialDeliveries(scope, orderId));
        result.put("handoffs", store.orderHandoffs(scope, orderId));
        result.put("confirmedQuantity", pod == null ? partial : pod.get("deliveredQuantity"));
        result.put("remainingQuantity", pod == null ? amount(order, "quantity").subtract(partial) : null);
        var lane = tripId == null ? null : store.executionLane(scope, tripId);
        boolean intermediate = isIntermediate(lane);
        var shipment = multimodal.view(scope, orderId);
        boolean multimodalInbound = shipment != null && java.util.Objects.equals(tripId, shipment.get("inboundTripId"));
        result.put("multimodal", shipment);
        result.put("mayStartMultimodal", shipment == null && multimodal.mayStart(order, trip));
        result.put("mayHandoff", tripId != null && !multimodalInbound && pod == null && (intermediate || partial.signum() > 0)
            && deliveryCompletedAt(scope, tripId, order) != null
            && store.stops(scope, tripId).stream().allMatch(stop -> "COMPLETED".equals(stop.get("status"))));
        result.put("mayStartConsignment", tripId != null && lane == null && "PRIMARY".equals(order.get("serviceType"))
            && "DRAFT".equals(store.tripHeader(scope, tripId).get("status")) && store.linkedOrders(scope, tripId).size() == 1);
        return result;
    }

    @Transactional(noRollbackFor = DispatchPolicyService.BlockedDispatch.class)
    public Map<String, Object> actOnTrip(TransportScope scope, UUID tripId, ActionInput input) {
        store.lockBranch(scope);
        Map<String, Object> trip = store.tripHeader(scope, tripId);
        String status = string(trip, "status");
        LocalDateTime at = actualTime(scope, input.occurredAt());
        String action = input.action();
        if (EN_ROUTE.contains(status) || "DELIVERED".equals(status)) {
            ensureAfterDispatch(scope, tripId, at);
        }
        switch (action) {
            case "PLAN" -> {
                requireStatus(status, "DRAFT", "Only a draft trip can be planned");
                planning.requireReady(scope, tripId);
                changeStatus(scope, tripId, "PLANNED");
                store.event(scope, tripId, null, "PLANNED", clean(input.note()), at, null);
            }
            case "DISPATCH" -> {
                requireStatus(status, "PLANNED", "Only a planned trip can be dispatched");
                planning.requireBookingWindow(scope, tripId, at, input.eta());
                if (!dispatchPolicies.checkDispatch(scope, tripId, trip)) planning.requireReady(scope, tripId);
                changeStatus(scope, tripId, "DISPATCHED");
                store.event(scope, tripId, null, "DISPATCHED", clean(input.note()), at, null);
                if (input.eta() != null) {
                    updateEta(scope, tripId, at, input.eta());
                }
            }
            case "DEPART" -> {
                if (!Set.of("DISPATCHED", "DELAYED").contains(status)) {
                    throw conflict("Only dispatched or delayed trips can depart or resume");
                }
                borders.requireNoPendingClearance(scope, tripId);
                changeStatus(scope, tripId, "IN_TRANSIT");
                store.event(scope, tripId, null, "DEPARTED", clean(input.note()), at, input.eta());
                if (input.eta() != null) {
                    updateEta(scope, tripId, at, input.eta());
                }
            }
            case "ARRIVE_STOP", "COMPLETE_STOP" -> {
                if (!EN_ROUTE.contains(status)) {
                    throw conflict("Dispatch the trip before recording stop updates");
                }
                recordStop(scope, tripId, input, at, "COMPLETE_STOP".equals(action));
                updateDeliveryStatus(scope, tripId, at);
            }
            case "ADD_EVENT", "ADJUST_ETA" -> recordEvent(scope, tripId, status, input, at, "ADJUST_ETA".equals(action));
            case "CLOSE" -> {
                requireStatus(status, "DELIVERED", "All stops and proofs of delivery must be complete before closing");
                changeStatus(scope, tripId, "CLOSED");
                store.event(scope, tripId, null, "CLOSED", clean(input.note()), at, null);
            }
            case "CANCEL" -> {
                if (!Set.of("DRAFT", "PLANNED").contains(status)) {
                    throw conflict("Only draft or planned trips can be cancelled");
                }
                if (store.executionLane(scope, tripId) != null) {
                    throw conflict("Reschedule this shipment handoff on the trip sheet so its remaining quantity stays assigned");
                }
                changeStatus(scope, tripId, "CANCELLED");
                planning.releaseOrders(scope, tripId, uuid(trip, "loadId"));
                store.event(scope, tripId, null, "CANCELLED", clean(input.note()), at, null,
                    masters.reason(scope,input.reasonCodeId(),input.note(),Set.of("CANCELLATION")));
            }
            default -> throw invalid("Unknown trip action");
        }
        store.audit(scope, "trip." + action.toLowerCase(Locale.ROOT), "transport_trip", tripId);
        return store.trip(scope, tripId);
    }

    @Transactional
    public Map<String, Object> reassign(TransportScope scope, UUID tripId, ReassignInput request) {
        store.lockBranch(scope);
        var trip = store.tripHeader(scope, tripId);
        var replay = store.first(scope, """
            SELECT old_vehicle_id,new_vehicle_id,old_driver_id,new_driver_id,reason
            FROM transport_assignment_changes WHERE tenant_id=? AND branch_id=? AND trip_id=? AND request_key=?
            """, tripId, request.requestKey());
        if (replay != null) {
            if (!request.expectedVehicleId().equals(uuid(replay, "oldVehicleId"))
                    || !request.expectedDriverId().equals(uuid(replay, "oldDriverId"))
                    || !request.vehicleId().equals(uuid(replay, "newVehicleId"))
                    || !request.driverId().equals(uuid(replay, "newDriverId"))
                    || !request.reason().strip().equals(string(replay, "reason"))) {
                throw conflict("This reassignment request key was used with different details");
            }
            return store.trip(scope, tripId);
        }
        if (trip.get("carrierAwardId") != null) {
            throw conflict("Carrier-awarded trips require an agreed carrier recovery before changing the assignment");
        }
        requireReassignment(scope, trip, request);
        applyReassignment(scope, tripId, request);
        return store.trip(scope, tripId);
    }

    void requireReassignment(TransportScope scope, Map<String, Object> trip, ReassignInput request) {
        if (!EN_ROUTE.contains(trip.get("status"))) throw conflict("Only an active trip can be reassigned here");
        if (!request.expectedVehicleId().equals(uuid(trip, "vehicleId"))
                || !request.expectedDriverId().equals(uuid(trip, "driverId"))) {
            throw conflict("The assignment changed. Refresh this trip before reassigning it");
        }
        if (request.vehicleId().equals(request.expectedVehicleId()) && request.driverId().equals(request.expectedDriverId())) {
            throw invalid("Choose a different vehicle or driver");
        }
        planning.requireReplacementReady(scope, trip, request);
    }

    void applyReassignment(TransportScope scope, UUID tripId, ReassignInput request) {
        String reason = request.reason().strip();
        UUID change = jdbc.queryForObject("""
            INSERT INTO transport_assignment_changes (tenant_id,branch_id,trip_id,request_key,old_vehicle_id,
                new_vehicle_id,old_driver_id,new_driver_id,reason,created_by)
            VALUES (?,?,?,?,?,?,?,?,?,?) RETURNING id
            """, UUID.class, scope.tenantId(), scope.branchId(), tripId, request.requestKey(), request.expectedVehicleId(),
            request.vehicleId(), request.expectedDriverId(), request.driverId(), reason, scope.userId());
        jdbc.update("""
            UPDATE transport_trips SET vehicle_id=?,driver_id=?,updated_at=now()
            WHERE tenant_id=? AND branch_id=? AND id=?
            """, request.vehicleId(), request.driverId(), scope.tenantId(), scope.branchId(), tripId);
        store.event(scope, tripId, null, "ASSIGNMENT_CHANGED", reason, store.localNow(scope), null);
        store.audit(scope, "trip.reassigned", "transport_assignment_change", change);
    }

    @Transactional
    public Map<String, Object> startConsignment(TransportScope scope, UUID tripId, UUID orderId, StartConsignmentInput request) {
        store.lockBranch(scope);
        var trip = store.tripHeader(scope, tripId);
        var order = store.order(scope, orderId);
        String hub = request.hub().strip();
        String reason = request.reason().strip();
        var existing = store.executionLane(scope, tripId);
        if (existing != null && "PRIMARY".equals(existing.get("kind")) && orderId.equals(uuid(existing, "orderId"))
                && hub.equals(existing.get("deliveryLocation")) && reason.equals(existing.get("reason"))) {
            return store.trip(scope, tripId);
        }
        if (existing != null || !"DRAFT".equals(trip.get("status")) || !tripId.equals(uuid(order, "tripId"))
                || !"PRIMARY".equals(order.get("serviceType")) || store.linkedOrders(scope, tripId).size() != 1
                || trip.get("loadId") != null) {
            throw conflict("Start a consignment on a draft primary trip with one order and no separate load");
        }
        String pickup = string(order, "pickupLocation");
        if (hub.equalsIgnoreCase(pickup) || hub.equalsIgnoreCase(string(order, "deliveryLocation"))) {
            throw invalid("Enter a hub different from the pickup and final delivery sites");
        }
        var stops = store.stops(scope, tripId);
        if (stops.size() != 2 || !TransportPlanning.isStop(stops.getFirst(), "PICKUP", pickup)
                || !TransportPlanning.isStop(stops.getLast(), "DELIVERY", string(order, "deliveryLocation"))) {
            throw conflict("Use a two-stop draft with the original pickup and delivery to initialize a hub handoff");
        }
        if (trip.get("plannedDispatchAt") == null) throw invalid("Enter the primary dispatch time first");
        jdbc.update("""
            INSERT INTO transport_consignment_legs(tenant_id,branch_id,trip_id,order_id,pickup_location,delivery_location,reason,created_by)
            VALUES (?,?,?,?,?,?,?,?)
            """, scope.tenantId(), scope.branchId(), tripId, orderId, pickup, hub, reason, scope.userId());
        jdbc.update("""
            UPDATE transport_stops SET location=?,appointment_at=NULL,contact=NULL,load_action='HUB_HANDOFF'
            WHERE tenant_id=? AND branch_id=? AND trip_id=? AND id=?
            """, hub, scope.tenantId(), scope.branchId(), tripId, uuid(stops.getLast(), "id"));
        store.event(scope, tripId, null, "PRIMARY_HUB_PLANNED", hub + " · " + reason, store.localNow(scope), null);
        store.audit(scope, "order.primary_hub_planned", "transport_order", orderId);
        return store.trip(scope, tripId);
    }

    @Transactional
    public Map<String, Object> handoff(TransportScope scope, UUID sourceId, UUID orderId, HandoffInput request) {
        store.lockBranch(scope);
        var source = store.tripHeader(scope, sourceId);
        var order = store.order(scope, orderId);
        if (multimodal.inbound(scope, sourceId, orderId)) {
            throw conflict("Record the terminal receipt on the multimodal shipment before onward movement");
        }
        var previous = store.first(scope, """
            SELECT source_trip_id,target_trip_id,quantity,pickup_location,reason,kind,planned_dispatch_at
            FROM transport_order_handoffs WHERE tenant_id=? AND branch_id=? AND order_id=? AND request_key=?
            """, orderId, request.requestKey());
        if (previous != null) {
            boolean recovery = "REDELIVERY".equals(previous.get("kind"));
            if (!sourceId.equals(uuid(previous, "sourceTripId")) || recovery != "REDELIVERY".equals(request.action())
                    || amount(previous, "quantity").compareTo(request.expectedRemainingQuantity()) != 0
                    || !Objects.equals(timestamp(previous, "plannedDispatchAt"), request.plannedDispatchAt())
                    || !request.reason().strip().equals(previous.get("reason"))
                    || ("SECONDARY".equals(previous.get("kind")) && !Objects.equals(clean(request.nextHub()), previous.get("deliveryLocation")))
                    || (recovery && !Objects.equals(clean(request.pickupLocation()), previous.get("pickupLocation")))) {
                throw conflict("This handoff request key was used with different details");
            }
            return store.trip(scope, uuid(previous, "targetTripId"));
        }
        if (!EN_ROUTE.contains(source.get("status")) || !sourceId.equals(uuid(order, "tripId"))) {
            throw conflict("The order must belong to the active source trip");
        }
        if (store.pod(scope, sourceId, orderId) != null || deliveryCompletedAt(scope, sourceId, order) == null) {
            throw conflict("Complete the current delivery stop before arranging the handoff");
        }
        if (store.stops(scope, sourceId).stream().anyMatch(stop -> !"COMPLETED".equals(stop.get("status")))) {
            throw conflict("Complete the remaining stops before arranging this handoff");
        }
        LocalDateTime now = store.localNow(scope);
        if (earlierMinute(request.plannedDispatchAt(), now)) throw invalid("Handoff dispatch cannot be in the past");
        BigDecimal quantity = amount(order, "quantity");
        BigDecimal partial = amount(store.deliveryProgress(scope, orderId), "partialQuantity");
        BigDecimal remaining = quantity.subtract(partial);
        if (remaining.signum() <= 0 || remaining.compareTo(request.expectedRemainingQuantity()) != 0) {
            throw conflict("The open quantity changed. Refresh the order before creating a handoff");
        }
        var lane = store.executionLane(scope, sourceId);
        String kind;
        String pickup;
        String destination = string(order, "deliveryLocation");
        if ("REDELIVERY".equals(request.action())) {
            pickup = clean(request.pickupLocation());
            if (isIntermediate(lane) || partial.signum() <= 0 || pickup == null) {
                throw invalid("Record a partial delivery and enter the remaining cargo's pickup location");
            }
            kind = "REDELIVERY";
        } else {
            if (!isIntermediate(lane)) throw conflict("Only a completed primary or secondary leg can hand off at a hub");
            pickup = string(lane, "deliveryLocation");
            boolean primary = "PRIMARY".equals(lane.get("kind"));
            kind = primary ? "SECONDARY" : "LAST_MILE";
            if (primary) {
                String hub = clean(request.nextHub());
                if (hub == null || hub.equalsIgnoreCase(pickup) || hub.equalsIgnoreCase(destination)
                        || hub.equalsIgnoreCase(string(order, "pickupLocation"))) {
                    throw invalid("Enter a separate destination hub for the secondary leg");
                }
                destination = hub;
            }
        }
        BigDecimal weight = amount(order, "weightTonnes").multiply(remaining).divide(quantity, 3, RoundingMode.CEILING);
        UUID targetId = jdbc.queryForObject("""
            INSERT INTO transport_trips(tenant_id,branch_id,status,cargo_description,quantity,unit,
                weight_tonnes,equipment,rate,planned_dispatch_at,purpose,notes)
            VALUES (?,?,'DRAFT',?,?,?,?,?,0,?,'PICKUP_DELIVERY',?) RETURNING id
            """, UUID.class, scope.tenantId(), scope.branchId(), string(order, "cargoDescription"), remaining,
            string(order, "unit"), weight, string(order, "equipment"), request.plannedDispatchAt(), request.reason().strip());
        jdbc.update("""
            INSERT INTO transport_trip_orders(tenant_id,branch_id,trip_id,order_id) VALUES (?,?,?,?)
            """, scope.tenantId(), scope.branchId(), targetId, orderId);
        jdbc.update("""
            INSERT INTO transport_stops(tenant_id,branch_id,trip_id,sequence,type,location,quantity)
            VALUES (?,?,?,1,'PICKUP',?,?),(?,?,?,2,'DELIVERY',?,?)
            """, scope.tenantId(), scope.branchId(), targetId, pickup, remaining,
            scope.tenantId(), scope.branchId(), targetId, destination, remaining);
        UUID handoff = jdbc.queryForObject("""
            INSERT INTO transport_order_handoffs(tenant_id,branch_id,order_id,source_trip_id,target_trip_id,request_key,
                sequence,kind,quantity,pickup_location,delivery_location,reason,planned_dispatch_at,created_by)
            VALUES (?,?,?,?,?,?,(SELECT coalesce(max(sequence),0)+1 FROM transport_order_handoffs
                WHERE tenant_id=? AND branch_id=? AND order_id=?),?,?,?,?,?,?,?) RETURNING id
            """, UUID.class, scope.tenantId(), scope.branchId(), orderId, sourceId, targetId, request.requestKey(),
            scope.tenantId(), scope.branchId(), orderId, kind, remaining, pickup, destination, request.reason().strip(),
            request.plannedDispatchAt(), scope.userId());
        jdbc.update("""
            UPDATE transport_orders SET original_trip_id=coalesce(original_trip_id,trip_id),
                trip_id=?,load_id=NULL,status='PLANNED',updated_at=now()
            WHERE tenant_id=? AND branch_id=? AND id=?
            """, targetId, scope.tenantId(), scope.branchId(), orderId);
        String trace = string(order, "reference") + " · " + request.reason().strip();
        store.event(scope, sourceId, null, "CARGO_HANDED_OFF", trace, now, null);
        store.event(scope, targetId, null, "CARGO_HANDOFF_PLANNED", trace, now, null);
        store.audit(scope, "order.handed_off", "transport_order_handoff", handoff);
        updateDeliveryStatus(scope, sourceId, now);
        return store.trip(scope, targetId);
    }

    @Transactional
    public Map<String, Object> savePod(TransportScope scope, UUID tripId, UUID orderId, PodInput request, MultipartFile file) {
        store.lockBranch(scope);
        Map<String, Object> trip = store.tripHeader(scope, tripId);
        Map<String, Object> order = store.order(scope, orderId);
        Attachment evidence = file == null || file.isEmpty() ? null : attachment(file);
        boolean partial = "PART_DELIVERY".equals(request.condition());
        String fingerprint = request.requestKey() != null || partial ? podFingerprint(request, evidence) : null;
        UUID key = partial && request.requestKey() == null
            ? UUID.nameUUIDFromBytes(fingerprint.getBytes(StandardCharsets.US_ASCII)) : request.requestKey();
        if (key != null) {
            var previous = findProof(scope, tripId, orderId, key, fingerprint, true);
            if (previous != null) return previous;
        }
        if (!EN_ROUTE.contains(trip.get("status"))) {
            throw conflict("Proof can be recorded for a dispatched trip before closure");
        }
        if (!tripId.equals(order.get("tripId"))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Order is not assigned to this trip in this branch");
        }
        if (store.pod(scope, tripId, orderId) != null) {
            throw conflict("Proof of delivery is already recorded for this order");
        }
        if (isIntermediate(store.executionLane(scope, tripId))) {
            throw conflict("Record the shipment handoff at the hub. Customer proof belongs to the final delivery leg");
        }
        LocalDateTime deliveredAt = actualTime(scope, request.deliveredAt());
        LocalDateTime completedAt = deliveryCompletedAt(scope, tripId, order);
        if (completedAt == null) {
            throw conflict("Complete this order's delivery stop before recording proof");
        }
        if (earlierMinute(deliveredAt, completedAt)) {
            throw invalid("Delivery time cannot be before the delivery stop was completed");
        }
        String notes = clean(request.notes());
        var reason=masters.reason(scope,request.reasonCodeId(),notes,switch(request.condition()) {
            case "PART_DELIVERY" -> Set.of("PARTIAL_DELIVERY","DAMAGE");
            case "DAMAGE" -> Set.of("DAMAGE");
            case "SHORTAGE" -> Set.of("FAILED_DELIVERY","PARTIAL_DELIVERY","DAMAGE");
            default -> Set.of("FAILED_DELIVERY");
        });
        if (order.get("masterSnapshot") instanceof tools.jackson.databind.JsonNode links) {
            String method=links.path("consignee").path("details").path("podMethod").asText("");
            switch(method) {
                case "SIGNATURE","RECEIVER_SIGNED" -> {
                    if (!"RECEIVER_SIGNED".equals(request.signature())) throw invalid("This consignee requires a receiver signature");
                }
                case "STAMP","PHOTO" -> {
                    if (evidence==null) throw invalid("Attach the required proof for this consignee");
                }
                case "OTP","DIGITAL_CONFIRMATION" -> {
                    if (!"DIGITAL_CONFIRMATION".equals(request.signature())||clean(request.reference())==null)
                        throw invalid("Record the digital confirmation and its reference for this consignee");
                }
                default -> { }
            }
        }
        BigDecimal quantity = request.deliveredQuantity();
        if ((!"GOOD".equals(request.condition()) || "UNAVAILABLE".equals(request.signature())) && notes == null) {
            throw invalid("Notes are required for a delivery discrepancy or an unavailable signature");
        }
        var progress = store.deliveryProgress(scope, orderId);
        BigDecimal confirmed = amount(progress, "partialQuantity");
        BigDecimal remaining = amount(order, "quantity").subtract(confirmed);
        if (request.expectedRemainingQuantity() != null && request.expectedRemainingQuantity().compareTo(remaining) != 0) {
            throw conflict("Delivery quantities changed. Refresh the order before recording another proof");
        }
        LocalDateTime prior = timestamp(progress, "lastPartialAt");
        if (prior != null && deliveredAt.isBefore(prior)) {
            throw invalid("Delivery time cannot precede an earlier delivery proof on the order");
        }
        if (quantity != null && quantity.compareTo(remaining) > 0) {
            throw invalid("Delivered quantity cannot exceed the order's remaining quantity");
        }
        if (partial) {
            if (quantity == null || quantity.signum() <= 0 || quantity.compareTo(remaining) >= 0) {
                throw invalid("A partial delivery requires a positive quantity below the remaining quantity");
            }
            return savePartial(scope, tripId, orderId, request, evidence, deliveredAt, notes, quantity, key, fingerprint,reason);
        }
        if ("GOOD".equals(request.condition()) && quantity != null && quantity.compareTo(remaining) < 0) {
            throw invalid("Record shortage or part delivery when the delivered quantity is below the order quantity");
        }
        BigDecimal cumulative = quantity != null ? confirmed.add(quantity)
            : ("GOOD".equals(request.condition()) ? confirmed.add(remaining) : null);
        UUID podId = jdbc.queryForObject("""
            INSERT INTO transport_pods (tenant_id,branch_id,trip_id,order_id,receiver,delivered_at,condition,signature,
                notes,delivered_quantity,reference,file_name,content_type,file_bytes,request_key,request_fingerprint,reason_code_id,reason_snapshot)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,cast(? AS jsonb)) RETURNING id
            """, UUID.class, scope.tenantId(), scope.branchId(), tripId, orderId, request.receiver().strip(), deliveredAt,
            request.condition(), request.signature(), notes, cumulative, clean(request.reference()),
            evidence == null ? null : evidence.fileName(), evidence == null ? null : evidence.contentType(),
            evidence == null ? null : evidence.bytes(), request.requestKey(), fingerprint,request.reasonCodeId(),
            TransportMasterDefaults.snapshot(reason));
        jdbc.update("""
            UPDATE transport_orders SET status='DELIVERED',updated_at=now()
            WHERE tenant_id=? AND branch_id=? AND id=?
            """, scope.tenantId(), scope.branchId(), orderId);
        store.event(scope, tripId, null, "POD_RECORDED", order.get("reference") + " · " + request.condition(), deliveredAt, null,reason);
        store.audit(scope, "pod.recorded", "transport_pod", podId);
        updateDeliveryStatus(scope, tripId, deliveredAt);
        var proof = store.pod(scope, tripId, orderId);
        proof.put("terminal", true);
        return proof;
    }

    private Map<String, Object> savePartial(TransportScope scope, UUID tripId, UUID orderId, PodInput request,
            Attachment evidence, LocalDateTime deliveredAt, String notes, BigDecimal quantity, UUID key, String fingerprint,
            com.tmsone.platform.master.MasterCatalog.Entry reason) {
        UUID id = jdbc.queryForObject("""
            INSERT INTO transport_partial_deliveries (tenant_id,branch_id,trip_id,order_id,receiver,delivered_at,
                signature,notes,delivered_quantity,reference,file_name,content_type,file_bytes,request_key,request_fingerprint,recorded_by,
                reason_code_id,reason_snapshot)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,cast(? AS jsonb)) RETURNING id
            """, UUID.class, scope.tenantId(), scope.branchId(), tripId, orderId, request.receiver().strip(), deliveredAt,
            request.signature(), notes, quantity, clean(request.reference()), evidence == null ? null : evidence.fileName(),
            evidence == null ? null : evidence.contentType(), evidence == null ? null : evidence.bytes(),
            key, fingerprint, scope.userId(),request.reasonCodeId(),TransportMasterDefaults.snapshot(reason));
        store.event(scope, tripId, null, "PARTIAL_DELIVERY_RECORDED", quantity.toPlainString() + " delivered", deliveredAt, null,reason);
        store.audit(scope, "pod.partial_recorded", "transport_partial_delivery", id);
        return findProof(scope, tripId, orderId, key, fingerprint, false);
    }

    private Map<String, Object> findProof(TransportScope scope, UUID tripId, UUID orderId, UUID key, String fingerprint, boolean replayed) {
        var result = store.first(scope, """
            SELECT id,trip_id,receiver,delivered_at,condition,signature,notes,delivered_quantity,reference,file_name,
                   content_type,request_fingerprint,reason_code_id,reason_snapshot,true AS terminal
            FROM transport_pods WHERE tenant_id=? AND branch_id=? AND trip_id=? AND order_id=? AND request_key=?
            """, tripId, orderId, key);
        if (result == null) {
            result = store.first(scope, """
                SELECT id,trip_id,receiver,delivered_at,'PART_DELIVERY' AS condition,signature,notes,delivered_quantity,
                       reference,file_name,content_type,request_fingerprint,reason_code_id,reason_snapshot,false AS terminal
                FROM transport_partial_deliveries WHERE tenant_id=? AND branch_id=? AND trip_id=? AND order_id=? AND request_key=?
                """, tripId, orderId, key);
        }
        if (result != null) {
            if (!fingerprint.equals(result.remove("requestFingerprint"))) throw conflict("This delivery request key was used with different details");
            result.put("replayed", replayed);
        }
        return result;
    }

    private static String podFingerprint(PodInput input, Attachment evidence) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (Object field : new Object[]{input.receiver().strip(), input.deliveredAt(), input.condition(), input.signature(),
                    clean(input.notes()), clean(input.reference()), input.deliveredQuantity(), input.expectedRemainingQuantity(),
                    evidence == null ? null : evidence.fileName()}) {
                if (field == null) digest.update(ByteBuffer.allocate(4).putInt(-1).array());
                else {
                    String value = field instanceof BigDecimal number ? number.stripTrailingZeros().toPlainString() : field.toString();
                    byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
                    digest.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
                    digest.update(bytes);
                }
            }
            if (evidence != null) digest.update(evidence.bytes());
            if (input.reasonCodeId()!=null) digest.update(("reason:"+input.reasonCodeId()).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is unavailable", unavailable);
        }
    }

    Attachment downloadPod(TransportScope scope, UUID tripId, UUID orderId) {
        return download(scope, """
            SELECT file_name,content_type,file_bytes FROM transport_pods
            WHERE tenant_id=? AND branch_id=? AND trip_id=? AND order_id=? AND file_bytes IS NOT NULL
            """, "POD attachment", tripId, orderId);
    }

    Attachment downloadPartialDelivery(TransportScope scope, UUID tripId, UUID orderId, UUID proofId) {
        var row = store.require(scope, """
            SELECT file_name,content_type,file_bytes FROM transport_partial_deliveries
            WHERE tenant_id=? AND branch_id=? AND trip_id=? AND order_id=? AND id=? AND file_bytes IS NOT NULL
            """, "Partial delivery evidence", tripId, orderId, proofId);
        return new Attachment(string(row, "fileName"), string(row, "contentType"), (byte[]) row.get("fileBytes"));
    }

    @Transactional
    public Map<String, Object> attach(TransportScope scope, UUID tripId, String kind, MultipartFile file) {
        store.lockBranch(scope);
        var trip = store.tripHeader(scope, tripId);
        if (Set.of("CLOSED", "CANCELLED").contains(trip.get("status"))) {
            throw conflict("Documents cannot be added to a closed or cancelled trip");
        }
        String category = clean(kind);
        if (category == null || !category.matches("[A-Z][A-Z_]{0,59}")) {
            throw invalid("Choose a valid document type");
        }
        Attachment contents = attachment(file);
        UUID id = jdbc.queryForObject("""
            INSERT INTO transport_documents (tenant_id,branch_id,trip_id,kind,file_name,content_type,file_bytes)
            VALUES (?,?,?,?,?,?,?) RETURNING id
            """, UUID.class, scope.tenantId(), scope.branchId(), tripId, category,
            contents.fileName(), contents.contentType(), contents.bytes());
        store.event(scope, tripId, null, "DOCUMENT_ATTACHED", contents.fileName(), store.localNow(scope), null);
        store.audit(scope, "document.attached", "transport_document", id);
        return store.require(scope, """
            SELECT id,kind,file_name,content_type,created_at FROM transport_documents
            WHERE tenant_id=? AND branch_id=? AND trip_id=? AND id=?
            """, "Trip document", tripId, id);
    }

    Attachment downloadDocument(TransportScope scope, UUID tripId, UUID documentId) {
        return download(scope, """
            SELECT file_name,content_type,file_bytes FROM transport_documents
            WHERE tenant_id=? AND branch_id=? AND trip_id=? AND id=?
            """, "Trip document", tripId, documentId);
    }

    private Attachment download(TransportScope scope, String sql, String label, UUID tripId, UUID id) {
        var row = store.require(scope, sql, label, tripId, id);
        return new Attachment(string(row, "fileName"), string(row, "contentType"), (byte[]) row.get("fileBytes"));
    }

    private void recordStop(TransportScope scope, UUID tripId, ActionInput input, LocalDateTime at, boolean complete) {
        List<Map<String, Object>> stops = store.stops(scope, tripId);
        Map<String, Object> next = stops.stream().filter(stop -> !"COMPLETED".equals(stop.get("status")))
            .findFirst().orElseThrow(() -> conflict("All trip stops have already been completed"));
        UUID stopId = uuid(next, "id");
        if (input.stopId() != null && !stopId.equals(input.stopId())) {
            throw conflict("Update stops in their scheduled order");
        }
        if (complete && "BORDER_CHECKPOINT".equals(next.get("type"))) {
            borders.requireUnmanagedCompletion(scope, tripId, stopId);
        }
        for (Map<String, Object> prior : stops) {
            LocalDateTime completedAt = timestamp(prior, "completedAt");
            if (completedAt != null && earlierMinute(at, completedAt)) {
                throw invalid("This stop event cannot precede completion of an earlier stop");
            }
        }
        LocalDateTime arrived = timestamp(next, "arrivedAt");
        if (!complete && arrived != null) {
            throw conflict("Arrival is already recorded for this stop");
        }
        if (arrived != null && earlierMinute(at, arrived)) {
            throw invalid("Completion cannot precede arrival");
        }
        LocalDateTime effectiveAt = arrived != null && at.isBefore(arrived) ? arrived : at;
        jdbc.update("""
            UPDATE transport_stops SET status=?,arrived_at=coalesce(arrived_at,?),completed_at=?
            WHERE tenant_id=? AND branch_id=? AND trip_id=? AND id=?
            """, complete ? "COMPLETED" : "ARRIVED", effectiveAt, complete ? effectiveAt : null,
            scope.tenantId(), scope.branchId(), tripId, stopId);
        store.event(scope, tripId, stopId, complete ? "STOP_COMPLETED" : "STOP_ARRIVED", clean(input.note()), effectiveAt, null);
        if (input.eta() != null) {
            updateEta(scope, tripId, effectiveAt, input.eta());
        }
    }

    private void recordEvent(TransportScope scope, UUID tripId, String status, ActionInput input, LocalDateTime at, boolean adjustEta) {
        if (Set.of("CANCELLED", "CLOSED").contains(status)) {
            throw conflict("Events cannot be added to a closed or cancelled trip");
        }
        String type = adjustEta ? "ETA" : input.eventType();
        if (type == null || !EVENT_TYPES.contains(type)) {
            throw invalid("Choose a valid event type");
        }
        if (!EN_ROUTE.contains(status) && !Set.of("NOTE", "ETA").contains(type)) {
            throw conflict("Dispatch the trip before recording execution events");
        }
        if (input.stopId() != null) {
            if (!EN_ROUTE.contains(status)) {
                throw conflict("Stop events are available after dispatch");
            }
            store.require(scope, """
                SELECT id FROM transport_stops WHERE tenant_id=? AND branch_id=? AND trip_id=? AND id=?
                """, "Trip stop", tripId, input.stopId());
        }
        String note = clean(input.note());
        var reason=masters.reason(scope,input.reasonCodeId(),note,"DELAY".equals(type)?Set.of("DELAY"):Set.of());
        if ("DELAY".equals(type)) {
            if (note == null && reason==null) {
                throw invalid("Record the reason for the delay");
            }
            changeStatus(scope, tripId, "DELAYED");
        }
        if ("DEPARTURE".equals(type) || "RESUME".equals(type)) borders.requireNoPendingClearance(scope, tripId);
        if ("RESUME".equals(type)) {
            requireStatus(status, "DELAYED", "Only a delayed trip can resume");
            changeStatus(scope, tripId, "IN_TRANSIT");
        }
        if ("ETA".equals(type) && input.eta() == null) {
            throw invalid("Enter an estimated arrival time");
        }
        if (input.eta() != null) {
            if (Set.of("DRAFT", "PLANNED").contains(status)) {
                planning.requireBookingWindow(scope, tripId, null, input.eta());
            }
            updateEta(scope, tripId, at, input.eta());
        }
        store.event(scope, tripId, input.stopId(), type, note, at, input.eta(),reason);
    }

    private void updateEta(TransportScope scope, UUID tripId, LocalDateTime at, LocalDateTime eta) {
        if (earlierMinute(eta, at)) {
            throw invalid("Estimated arrival cannot be earlier than the status update");
        }
        jdbc.update("""
            UPDATE transport_trips SET latest_eta=?,updated_at=now() WHERE tenant_id=? AND branch_id=? AND id=?
            """, eta, scope.tenantId(), scope.branchId(), tripId);
    }

    private void updateDeliveryStatus(TransportScope scope, UUID tripId, LocalDateTime at) {
        var row = store.require(scope, """
            SELECT NOT EXISTS (
                SELECT 1 FROM transport_stops s WHERE (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id)
                AND s.status<>'COMPLETED'
            ) AND NOT EXISTS (
                SELECT 1 FROM transport_trip_orders o WHERE (o.tenant_id,o.branch_id,o.trip_id)=(t.tenant_id,t.branch_id,t.id)
                AND NOT EXISTS (
                    SELECT 1 FROM transport_pods p WHERE (p.tenant_id,p.branch_id,p.trip_id,p.order_id)
                         = (o.tenant_id,o.branch_id,o.trip_id,o.order_id)
                ) AND NOT EXISTS (
                    SELECT 1 FROM transport_order_handoffs h WHERE (h.tenant_id,h.branch_id,h.source_trip_id,h.order_id)
                         = (o.tenant_id,o.branch_id,o.trip_id,o.order_id)
                )
            ) AS complete FROM transport_trips t WHERE t.tenant_id=? AND t.branch_id=? AND t.id=?
            """, "Trip", tripId);
        if (Boolean.TRUE.equals(row.get("complete"))) {
            changeStatus(scope, tripId, "DELIVERED");
            store.event(scope, tripId, null, "DELIVERED", "All stops and proofs recorded", at, null);
            store.audit(scope, "trip.delivered", "transport_trip", tripId);
        }
    }

    private LocalDateTime deliveryCompletedAt(TransportScope scope, UUID tripId, Map<String, Object> order) {
        var incoming = store.executionLane(scope, tripId);
        String pickup = string(incoming == null ? order : incoming, "pickupLocation");
        String delivery = string(incoming == null ? order : incoming, "deliveryLocation");
        boolean loaded = false;
        for (Map<String, Object> stop : store.stops(scope, tripId)) {
            if (TransportPlanning.isStop(stop, "PICKUP", pickup)) {
                loaded = true;
            }
            if (loaded && TransportPlanning.isStop(stop, "DELIVERY", delivery)
                    && "COMPLETED".equals(stop.get("status"))) {
                return timestamp(stop, "completedAt");
            }
        }
        return null;
    }

    private static boolean isIntermediate(Map<String, Object> lane) {
        return lane != null && Set.of("PRIMARY", "SECONDARY").contains(lane.get("kind"));
    }

    private void changeStatus(TransportScope scope, UUID tripId, String status) {
        jdbc.update("""
            UPDATE transport_trips SET status=?,updated_at=now()
            WHERE tenant_id=? AND branch_id=? AND id=?
            """, status, scope.tenantId(), scope.branchId(), tripId);
        if (!"CANCELLED".equals(status)) {
            jdbc.update("""
                UPDATE transport_orders SET status=?,updated_at=now()
                WHERE tenant_id=? AND branch_id=? AND trip_id=? AND (status<>'DELIVERED' OR ?='CLOSED')
                """, status, scope.tenantId(), scope.branchId(), tripId, status);
        }
    }

    private void ensureAfterDispatch(TransportScope scope, UUID tripId, LocalDateTime at) {
        var row = store.first(scope, """
            SELECT occurred_at FROM transport_events WHERE tenant_id=? AND branch_id=? AND trip_id=?
            AND event_type='DISPATCHED' ORDER BY occurred_at LIMIT 1
            """, tripId);
        if (row != null && earlierMinute(at, timestamp(row, "occurredAt"))) {
            throw invalid("Event time cannot precede dispatch");
        }
    }

    private LocalDateTime actualTime(TransportScope scope, LocalDateTime requested) {
        LocalDateTime now = store.localNow(scope);
        if (requested != null && requested.isAfter(now.plusMinutes(5))) {
            throw invalid("An actual milestone time cannot be in the future");
        }
        return requested == null ? now : requested;
    }

    private static boolean earlierMinute(LocalDateTime first, LocalDateTime second) {
        return first.truncatedTo(ChronoUnit.MINUTES).isBefore(second.truncatedTo(ChronoUnit.MINUTES));
    }

    private static void requireStatus(String status, String allowed, String message) {
        if (!allowed.equals(status)) {
            throw conflict(message);
        }
    }

    private static Attachment attachment(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw invalid("Choose a PDF or photo to upload");
        }
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Maximum attachment size is 8 MB");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException error) {
            throw invalid("Could not read the attachment");
        }
        String contentType = detectedType(bytes);
        if (contentType == null) {
            throw invalid("Supported attachments are PDF, JPEG, PNG, GIF and WebP");
        }
        String raw = defaultString(file.getOriginalFilename(), "attachment").replace('\\', '/');
        String name = raw.substring(raw.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}]", "").strip();
        if (name.isBlank()) {
            name = "attachment";
        }
        if (name.length() > 160) {
            name = name.substring(0, 160);
        }
        return new Attachment(name, contentType, bytes);
    }

    private static String detectedType(byte[] bytes) {
        if (starts(bytes, 0, 0x25,0x50,0x44,0x46,0x2d)) return "application/pdf";
        if (starts(bytes, 0, 0xff,0xd8,0xff)) return "image/jpeg";
        if (starts(bytes, 0, 0x89,0x50,0x4e,0x47,0x0d,0x0a,0x1a,0x0a)) return "image/png";
        if (starts(bytes, 0, 0x47,0x49,0x46,0x38,0x37,0x61)
                || starts(bytes, 0, 0x47,0x49,0x46,0x38,0x39,0x61)) return "image/gif";
        if (starts(bytes, 0, 0x52,0x49,0x46,0x46)
                && starts(bytes, 8, 0x57,0x45,0x42,0x50)) return "image/webp";
        return null;
    }

    private static boolean starts(byte[] bytes, int offset, int... magic) {
        if (bytes.length < offset + magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if (Byte.toUnsignedInt(bytes[offset + i]) != magic[i]) {
                return false;
            }
        }
        return true;
    }

    record Attachment(String fileName, String contentType, byte[] bytes) { }
}
