package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportCatalog.*;
import static com.tmsone.platform.transport.TransportStore.*;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class BorderCheckpoints {
    private static final Set<String> ACTIVE = Set.of("DISPATCHED", "IN_TRANSIT", "DELAYED");
    private static final String MANAGED_CHECKPOINT_MESSAGE =
        "Resolve the customs checkpoint in Border & customs before continuing this trip";

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final TransportStore store;

    BorderCheckpoints(JdbcTemplate jdbc, TransportStore store) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
        this.store = store;
    }

    record Input(@NotNull UUID requestKey, @NotNull Action action,
                 @Pattern(regexp = "[A-Z]{2}") String originCountry,
                 @Pattern(regexp = "[A-Z]{2}") String destinationCountry,
                 @Size(max = 180) String brokerName, @Size(max = 120) String declarationReference,
                 @Size(max = 2000) String reason, @Size(max = 120) String releaseReference,
                 @Size(max = 180) String releaseAuthority, @Size(max = 180) String carrierName,
                 @Size(max = 40) String vehicleRegistration, @Size(max = 120) String handoffReference,
                 @Size(max = 120) String sealReference, LocalDateTime plannedDispatchAt, LocalDateTime eta) { }

    enum Action {
        REGISTER("BORDER_REGISTERED", "ARRIVED"), HOLD("CUSTOMS_HELD", "HELD"),
        RELEASE("CUSTOMS_RELEASED", "RELEASED"), CONTINUE("BORDER_CONTINUED", "CONTINUED"),
        HANDOFF("BORDER_HANDOFF", "HANDED_OFF");

        private final String event;
        private final String status;

        Action(String event, String status) {
            this.event = event;
            this.status = status;
        }
    }

    record View(UUID stopId, String location, String stopStatus, String status, boolean canAct,
                List<Map<String, Object>> history) { }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<View> read(TransportScope scope, UUID tripId) {
        var trip = store.tripHeader(scope, tripId);
        return views(scope, tripId, trip, store.stops(scope, tripId));
    }

    @Transactional
    public View act(TransportScope scope, UUID tripId, UUID stopId, Input input) {
        store.lockBranch(scope);
        var trip = store.tripHeader(scope, tripId);
        var stops = store.stops(scope, tripId);
        var views = views(scope, tripId, trip, stops);
        var current = view(views, stopId);
        String fingerprint = fingerprint(input);
        var replay = store.first(scope, """
            SELECT request_fingerprint FROM transport_border_checkpoint_actions
            WHERE tenant_id=? AND branch_id=? AND trip_id=? AND stop_id=? AND request_key=?
            """, tripId, stopId, input.requestKey());
        if (replay != null) {
            if (!fingerprint.equals(replay.get("requestFingerprint"))) {
                throw conflict("This checkpoint request key was used with different details");
            }
            return current;
        }
        if (!current.canAct()) throw conflict("Record arrival at the next border checkpoint on an active trip first");
        var checkpoint = stops.stream().filter(stop -> stopId.equals(stop.get("id"))).findFirst().orElseThrow();
        var now = store.localNow(scope);
        if (now.isBefore(timestamp(checkpoint, "arrivedAt").truncatedTo(ChronoUnit.SECONDS))) {
            throw conflict("A customs update cannot precede the recorded border arrival");
        }
        if (input.eta() != null && (input.eta().isBefore(now.truncatedTo(ChronoUnit.MINUTES))
                || !Set.of(Action.HOLD, Action.RELEASE).contains(input.action()))) {
            throw invalid("Enter an estimated arrival at or after this checkpoint update");
        }

        UUID vehicle = uuid(trip, "vehicleId");
        String vehicleCode = vehicle == null ? null : string(store.require(scope, """
            SELECT code FROM transport_resources WHERE tenant_id=? AND branch_id=? AND id=?
            """, "Trip vehicle", vehicle), "code");
        String tripStatus = string(trip, "status");
        UUID target = null;
        String eventNote;
        switch (input.action()) {
            case REGISTER -> {
                requireState(current, "ARRIVED");
                if (!current.history().isEmpty()) throw conflict("The checkpoint is already registered");
                String origin = required(input.originCountry(), "Origin country");
                String destination = required(input.destinationCountry(), "Destination country");
                if (origin.equals(destination)) throw invalid("Select different origin and destination countries");
                eventNote = origin + " → " + destination;
            }
            case HOLD -> {
                requireState(current, "ARRIVED");
                eventNote = required(input.reason(), "Hold reason");
                setStatus(scope, tripId, "DELAYED");
            }
            case RELEASE -> {
                requireState(current, "ARRIVED", "HELD");
                required(input.releaseAuthority(), "Release authority");
                eventNote = required(input.releaseReference(), "Customs release reference");
            }
            case CONTINUE -> {
                requireState(current, "RELEASED");
                var initial = current.history().getFirst();
                if (vehicle == null || !vehicle.equals(initial.get("vehicleId"))) {
                    throw conflict("Use a carrier handoff when the original truck cannot continue");
                }
                completeCheckpoint(scope, tripId, stopId, now);
                boolean customsDelay = current.history().stream().anyMatch(event -> "HOLD".equals(event.get("action"))
                    && !"DELAYED".equals(event.get("previousTripStatus")));
                if (customsDelay || "DISPATCHED".equals(tripStatus)) setStatus(scope, tripId, "IN_TRANSIT");
                eventNote = vehicleCode;
            }
            case HANDOFF -> {
                requireState(current, "RELEASED");
                required(input.carrierName(), "Receiving carrier");
                required(input.vehicleRegistration(), "Receiving vehicle registration");
                eventNote = required(input.handoffReference(), "Handoff reference");
                required(input.reason(), "Reason and custody condition");
                if (input.plannedDispatchAt() == null || input.plannedDispatchAt().isBefore(now.truncatedTo(ChronoUnit.MINUTES))) {
                    throw invalid("Enter an onward dispatch time at or after the handoff");
                }
                target = handoff(scope, tripId, trip, stops, checkpoint, input, now);
            }
            default -> throw invalid("Unknown border checkpoint action");
        }

        var values = params(scope, "trip", tripId, "stop", stopId, "sequence", current.history().size() + 1,
            "key", input.requestKey(), "fingerprint", fingerprint, "action", input.action().name(), "now", now,
            "actor", scope.userId(), "vehicle", vehicle, "vehicleCode", vehicleCode, "tripStatus", tripStatus,
            "origin", input.originCountry(), "destination", input.destinationCountry(), "broker", clean(input.brokerName()),
            "declaration", clean(input.declarationReference()), "reason", clean(input.reason()),
            "releaseReference", clean(input.releaseReference()), "releaseAuthority", clean(input.releaseAuthority()),
            "carrierName", clean(input.carrierName()), "vehicleRegistration", clean(input.vehicleRegistration()),
            "handoffReference", clean(input.handoffReference()), "sealReference", clean(input.sealReference()),
            "plannedDispatchAt", input.plannedDispatchAt(), "eta", input.eta(), "target", target);
        named.update("""
            INSERT INTO transport_border_checkpoint_actions (tenant_id,branch_id,trip_id,stop_id,sequence,request_key,
                request_fingerprint,action,occurred_at,recorded_by,vehicle_id,vehicle_code,previous_trip_status,
                origin_country,destination_country,broker_name,declaration_reference,reason,release_reference,
                release_authority,carrier_name,vehicle_registration,handoff_reference,seal_reference,planned_dispatch_at,eta,target_trip_id)
            VALUES (:tenant,:branch,:trip,:stop,:sequence,:key,:fingerprint,:action,:now,:actor,:vehicle,:vehicleCode,:tripStatus,
                :origin,:destination,:broker,:declaration,:reason,:releaseReference,:releaseAuthority,:carrierName,
                :vehicleRegistration,:handoffReference,:sealReference,:plannedDispatchAt,:eta,:target)
            """, values);
        if (input.eta() != null) jdbc.update("""
            UPDATE transport_trips SET latest_eta=?,updated_at=now() WHERE tenant_id=? AND branch_id=? AND id=?
            """, input.eta(), scope.tenantId(), scope.branchId(), tripId);
        store.event(scope, tripId, stopId, input.action().event, eventNote, now, input.eta());
        store.audit(scope, "border." + input.action().name().toLowerCase(java.util.Locale.ROOT), "transport_trip", tripId);
        return view(views(scope, tripId, store.tripHeader(scope, tripId), store.stops(scope, tripId)), stopId);
    }

    void requireUnmanagedCompletion(TransportScope scope, UUID tripId, UUID stopId) {
        if (store.first(scope, """
            SELECT 1 AS managed FROM transport_border_checkpoint_actions
            WHERE tenant_id=? AND branch_id=? AND trip_id=? AND stop_id=? LIMIT 1
            """, tripId, stopId) != null) throw conflict(MANAGED_CHECKPOINT_MESSAGE);
    }

    void requireNoPendingClearance(TransportScope scope, UUID tripId) {
        if (store.first(scope, """
            SELECT 1 AS managed FROM transport_stops s
            WHERE s.tenant_id=? AND s.branch_id=? AND s.trip_id=? AND s.type='BORDER_CHECKPOINT' AND s.status='ARRIVED'
            AND EXISTS (SELECT 1 FROM transport_border_checkpoint_actions e
                WHERE (e.tenant_id,e.branch_id,e.trip_id,e.stop_id)=(s.tenant_id,s.branch_id,s.trip_id,s.id)) LIMIT 1
            """, tripId) != null) throw conflict(MANAGED_CHECKPOINT_MESSAGE);
    }

    private UUID handoff(TransportScope scope, UUID tripId, Map<String, Object> trip, List<Map<String, Object>> stops,
                         Map<String, Object> checkpoint, Input input, LocalDateTime now) {
        var orders = store.linkedOrders(scope, tripId);
        if (orders.size() != 1 || trip.get("loadId") != null || stops.size() != 3
                || !"PICKUP".equals(stops.getFirst().get("type")) || !checkpoint.equals(stops.get(1))
                || !"DELIVERY".equals(stops.getLast().get("type")) || !"PENDING".equals(stops.getLast().get("status"))) {
            throw conflict("A border handoff requires a single order and a pickup, border checkpoint and final delivery");
        }
        var order = orders.getFirst();
        UUID orderId = uuid(order, "id");
        if (!tripId.equals(order.get("tripId")) || store.pod(scope, tripId, orderId) != null
                || amount(store.deliveryProgress(scope, orderId), "partialQuantity").signum() > 0
                || !TransportPlanning.isStop(stops.getLast(), "DELIVERY", string(order, "deliveryLocation"))) {
            throw conflict("The full original order must still be assigned to this trip and awaiting final delivery");
        }
        var quantity = amount(order, "quantity");
        String pickup = string(checkpoint, "location");
        String destination = string(order, "deliveryLocation");
        String reason = input.reason().strip();
        String custodyNote = input.carrierName().strip() + " · " + input.vehicleRegistration().strip()
            + " · " + input.handoffReference().strip();
        UUID targetId = jdbc.queryForObject("""
            INSERT INTO transport_trips (tenant_id,branch_id,status,cargo_description,quantity,unit,weight_tonnes,equipment,
                rate,planned_dispatch_at,purpose,notes,container_id,container_code,container_name,container_version,
                container_size_ft,container_type,container_tare_tonnes,container_payload_tonnes,container_trailer_id)
            SELECT tenant_id,branch_id,'DRAFT',?,?,?, ?,?,0,?,'PICKUP_DELIVERY',?,container_id,container_code,
                container_name,container_version,container_size_ft,container_type,container_tare_tonnes,
                container_payload_tonnes,container_trailer_id
            FROM transport_trips WHERE tenant_id=? AND branch_id=? AND id=? RETURNING id
            """, UUID.class, string(order, "cargoDescription"), quantity, string(order, "unit"), amount(order, "weightTonnes"),
            string(order, "equipment"), input.plannedDispatchAt(), custodyNote, scope.tenantId(), scope.branchId(), tripId);
        jdbc.update("INSERT INTO transport_trip_orders (tenant_id,branch_id,trip_id,order_id) VALUES (?,?,?,?)",
            scope.tenantId(), scope.branchId(), targetId, orderId);
        jdbc.update("""
            INSERT INTO transport_stops (tenant_id,branch_id,trip_id,sequence,type,location,quantity)
            VALUES (?,?,?,1,'PICKUP',?,?),(?,?,?,2,'DELIVERY',?,?)
            """, scope.tenantId(), scope.branchId(), targetId, pickup, quantity,
            scope.tenantId(), scope.branchId(), targetId, destination, quantity);
        jdbc.update("""
            INSERT INTO transport_order_handoffs (tenant_id,branch_id,order_id,source_trip_id,target_trip_id,request_key,
                sequence,kind,quantity,pickup_location,delivery_location,reason,planned_dispatch_at,created_by)
            SELECT ?,?,?,?,?,?,coalesce(max(sequence),0)+1,'BORDER',?,?,?,?,?,?
            FROM transport_order_handoffs WHERE tenant_id=? AND branch_id=? AND order_id=?
            """, scope.tenantId(), scope.branchId(), orderId, tripId, targetId, input.requestKey(), quantity, pickup,
            destination, reason, input.plannedDispatchAt(), scope.userId(), scope.tenantId(), scope.branchId(), orderId);
        jdbc.update("""
            UPDATE transport_orders SET original_trip_id=coalesce(original_trip_id,trip_id),trip_id=?,load_id=NULL,
                status='PLANNED',updated_at=now() WHERE tenant_id=? AND branch_id=? AND id=?
            """, targetId, scope.tenantId(), scope.branchId(), orderId);
        completeCheckpoint(scope, tripId, uuid(checkpoint, "id"), now);
        setStatus(scope, tripId, "CLOSED");
        store.event(scope, targetId, null, "BORDER_HANDOFF_PLANNED", custodyNote, now, null);
        store.audit(scope, "trip.created", "transport_trip", targetId);
        return targetId;
    }

    private List<View> views(TransportScope scope, UUID tripId, Map<String, Object> trip, List<Map<String, Object>> stops) {
        var history = store.rows(scope, """
            SELECT e.stop_id,e.action,e.occurred_at,e.recorded_at,e.recorded_by,e.vehicle_id,e.vehicle_code,e.previous_trip_status,
                e.origin_country,e.destination_country,e.broker_name,e.declaration_reference,e.reason,e.release_reference,
                e.release_authority,e.carrier_name,e.vehicle_registration,e.handoff_reference,e.seal_reference,
                e.planned_dispatch_at,e.eta,e.target_trip_id,t.reference AS target_trip_reference
            FROM transport_border_checkpoint_actions e
            LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(e.tenant_id,e.branch_id,e.target_trip_id)
            WHERE e.tenant_id=? AND e.branch_id=? AND e.trip_id=? ORDER BY e.stop_id,e.sequence
            """, tripId).stream().collect(Collectors.groupingBy(row -> uuid(row, "stopId")));
        UUID next = stops.stream().filter(stop -> !"COMPLETED".equals(stop.get("status")))
            .map(stop -> uuid(stop, "id")).findFirst().orElse(null);
        return stops.stream().filter(stop -> "BORDER_CHECKPOINT".equals(stop.get("type"))).map(stop -> {
            UUID stopId = uuid(stop, "id");
            String stopStatus = string(stop, "status");
            var events = history.getOrDefault(stopId, List.of());
            String status = events.isEmpty() ? stopStatus : Action.valueOf(string(events.getLast(), "action")).status;
            return new View(stopId, string(stop, "location"), stopStatus, status,
                stopId.equals(next) && "ARRIVED".equals(stopStatus) && ACTIVE.contains(trip.get("status")), events);
        }).toList();
    }

    private static View view(List<View> checkpoints, UUID stopId) {
        return checkpoints.stream().filter(checkpoint -> stopId.equals(checkpoint.stopId())).findFirst()
            .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.NOT_FOUND, "Border checkpoint not found"));
    }

    private static void requireState(View view, String... statuses) {
        if (!Set.of(statuses).contains(view.status())) throw conflict("Refresh this checkpoint before recording the next action");
    }

    private void completeCheckpoint(TransportScope scope, UUID tripId, UUID stopId, LocalDateTime now) {
        jdbc.update("""
            UPDATE transport_stops SET status='COMPLETED',completed_at=greatest(arrived_at,?)
            WHERE tenant_id=? AND branch_id=? AND trip_id=? AND id=?
            """, now, scope.tenantId(), scope.branchId(), tripId, stopId);
    }

    private void setStatus(TransportScope scope, UUID tripId, String status) {
        jdbc.update("UPDATE transport_trips SET status=?,updated_at=now() WHERE tenant_id=? AND branch_id=? AND id=?",
            status, scope.tenantId(), scope.branchId(), tripId);
        jdbc.update("""
            UPDATE transport_orders SET status=?,updated_at=now()
            WHERE tenant_id=? AND branch_id=? AND trip_id=? AND status<>'DELIVERED'
            """, status, scope.tenantId(), scope.branchId(), tripId);
    }

    private static String required(String value, String label) {
        String cleaned = clean(value);
        if (cleaned == null) throw invalid(label + " is required");
        return cleaned;
    }

    private static String fingerprint(Input input) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            Object[] fields = {input.action(), input.originCountry(), input.destinationCountry(), clean(input.brokerName()),
                clean(input.declarationReference()), clean(input.reason()), clean(input.releaseReference()),
                clean(input.releaseAuthority()), clean(input.carrierName()), clean(input.vehicleRegistration()),
                clean(input.handoffReference()), clean(input.sealReference()), input.plannedDispatchAt(), input.eta()};
            for (Object field : fields) {
                String value = Objects.toString(field, "");
                digest.update((value.length() + ":" + value).getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
