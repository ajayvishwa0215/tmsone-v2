package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportCatalog.*;
import static com.tmsone.platform.transport.TransportInputs.*;
import static com.tmsone.platform.transport.TransportStore.*;

import com.tmsone.platform.fleet.DriverAvailabilityCalendar;
import com.tmsone.platform.master.MasterCatalog;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
class TransportPlanning {
    private static final Set<String> PRE_DISPATCH = Set.of("DRAFT", "PLANNED");
    private static final String TRIP_FIELDS = """
        status=:status,load_id=:loadId,cargo_description=:cargoDescription,quantity=:quantity,unit=:unit,
        weight_tonnes=:weightTonnes,equipment=:equipment,rate=:rate,vehicle_id=:vehicleId,trailer_id=:trailerId,
        driver_id=:driverId,helper_id=:helperId,planned_dispatch_at=:plannedDispatchAt,purpose=:purpose,notes=:notes,
        estimated_fuel=:fuel,estimated_driver_pay=:driverPay,estimated_tolls=:tolls,estimated_other=:other
        """;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final TransportStore store;
    private final TransportCatalog catalog;
    private final TransportMasterDefaults masters;
    private final MasterCatalog masterCatalog;
    private final TransportBookings bookings;
    private final DriverAvailabilityCalendar availability;

    TransportPlanning(JdbcTemplate jdbc, TransportStore store, TransportCatalog catalog,MasterCatalog masters,
            TransportBookings bookings, DriverAvailabilityCalendar availability) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
        this.store = store;
        this.catalog = catalog;
        this.masters = new TransportMasterDefaults(masters);
        this.masterCatalog = masters;
        this.bookings = bookings;
        this.availability = availability;
    }

    @Transactional(readOnly = true,isolation = Isolation.REPEATABLE_READ)
    public List<Map<String, Object>> trips(TransportScope scope) {
        return store.trips(scope);
    }

    Map<String, Object> trip(TransportScope scope, UUID id) {
        return store.trip(scope, id);
    }

    @Transactional
    public Map<String, Object> saveTrip(TransportScope scope, UUID tripId, TripInput input) {
        store.lockBranch(scope);
        Map<String, Object> old = tripId == null ? null : store.tripHeader(scope, tripId);
        if (old != null) {
            requireEditable(old);
        }
        var handoff = old == null ? null : store.executionLane(scope, tripId);
        if (handoff != null && (input.loadId() != null || input.orderIds() == null
                || !input.orderIds().equals(List.of(uuid(handoff, "orderId"))))) {
            throw invalid("A handoff trip keeps its original order and cannot use a separate load");
        }

        Map<String, Object> load = input.loadId() == null ? null : store.load(scope, input.loadId());
        List<UUID> orderIds = orderIds(scope, tripId, input, load);
        List<Map<String, Object>> orders = catalog.selectedOrders(scope, orderIds);
        ensureOrdersAvailable(orders, tripId, input.loadId());
        List<StopInput> stops = input.stops() == null ? List.of() : input.stops();
        UUID vehicleId = input.vehicleId() != null ? input.vehicleId() : load == null ? null : uuid(load, "vehicleId");
        catalog.resource(scope, vehicleId, "VEHICLE");
        catalog.resource(scope, input.trailerId(), "TRAILER");
        catalog.resource(scope, input.driverId(), "DRIVER");
        catalog.resource(scope, input.helperId(), "DRIVER");
        if (input.driverId() != null && input.driverId().equals(input.helperId())) {
            throw invalid("Primary driver and co-driver must be different people");
        }
        String status = defaultString(input.status(), "DRAFT");
        String requestedEquipment = input.equipment() != null ? input.equipment() : load == null ? null : string(load, "equipment");
        String equipment = compatibleEquipment(orders, requestedEquipment);
        BigDecimal totalWeight = handoff == null ? sum(orders, "weightTonnes") : amount(old, "weightTonnes");
        BigDecimal weight = input.weightTonnes() == null ? totalWeight : input.weightTonnes().max(totalWeight);
        BigDecimal quantity = handoff == null ? (input.quantity() == null ? sum(orders, "quantity") : input.quantity())
            : amount(handoff, "quantity");
        BigDecimal rate = handoff == null || "PRIMARY".equals(handoff.get("kind"))
            ? (input.rate() == null ? sum(orders, "rate") : input.rate()) : BigDecimal.ZERO;
        String cargo = clean(input.cargoDescription());
        String unit = clean(input.unit());
        if (!orders.isEmpty()) {
            if (cargo == null) {
                cargo = orders.size() == 1 ? string(orders.getFirst(), "cargoDescription") : "Consolidated cargo";
            }
            if (unit == null) {
                unit = string(orders.getFirst(), "unit");
            }
        }

        var parameters = params(scope, "id", tripId, "status", status, "loadId", input.loadId(),
            "cargoDescription", cargo, "quantity", quantity, "unit", unit, "weightTonnes", weight, "equipment", equipment,
            "rate", rate, "vehicleId", vehicleId, "trailerId", input.trailerId(), "driverId", input.driverId(),
            "helperId", input.helperId(), "plannedDispatchAt", input.plannedDispatchAt(), "purpose", input.purpose(),
            "notes", clean(input.notes()), "fuel", zero(input.estimatedFuel()), "driverPay", zero(input.estimatedDriverPay()),
            "tolls", zero(input.estimatedTolls()), "other", zero(input.estimatedOther()));
        if (old == null) {
            tripId = named.queryForObject("""
                INSERT INTO transport_trips (
                    tenant_id,branch_id,status,load_id,cargo_description,quantity,unit,weight_tonnes,equipment,rate,
                    vehicle_id,trailer_id,driver_id,helper_id,planned_dispatch_at,purpose,notes,
                    estimated_fuel,estimated_driver_pay,estimated_tolls,estimated_other)
                VALUES (
                    :tenant,:branch,:status,:loadId,:cargoDescription,:quantity,:unit,:weightTonnes,:equipment,:rate,
                    :vehicleId,:trailerId,:driverId,:helperId,:plannedDispatchAt,:purpose,:notes,:fuel,:driverPay,:tolls,:other)
                RETURNING id
                """, parameters, UUID.class);
        } else {
            if (handoff == null) {
                releaseOrders(scope, tripId, uuid(old, "loadId"));
                jdbc.update("DELETE FROM transport_trip_orders WHERE tenant_id=? AND branch_id=? AND trip_id=?",
                    scope.tenantId(), scope.branchId(), tripId);
            }
            clearRouteGeometry(scope,tripId);
            jdbc.update("DELETE FROM transport_stops WHERE tenant_id=? AND branch_id=? AND trip_id=?",
                scope.tenantId(), scope.branchId(), tripId);
            named.update("UPDATE transport_trips SET " + TRIP_FIELDS +
                ",updated_at=now() WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id", parameters);
        }
        saveContainer(scope,tripId,input,old,weight,equipment);
        if (handoff == null) linkOrders(scope, tripId, input.loadId(), orderIds);
        saveStops(scope, tripId, stops,orders);

        if ("PLANNED".equals(status)) {
            requireReady(scope, tripId);
        } else if (input.plannedDispatchAt() != null) {
            requireScheduled(scope, bookings.window(scope, tripId, null, null));
        }
        if (old == null || !status.equals(old.get("status"))) {
            store.event(scope, tripId, null, "PLANNED".equals(status) ? "PLANNED" : "DRAFT_SAVED",
                null, store.localNow(scope), null);
        }
        store.audit(scope, old == null ? "trip.created" : "trip.updated", "transport_trip", tripId);
        return trip(scope, tripId);
    }

    private void saveContainer(TransportScope scope, UUID tripId, TripInput input, Map<String, Object> previous,
            BigDecimal weight, String equipment) {
        boolean remove=Boolean.TRUE.equals(input.removeContainer());
        UUID prior=previous==null?null:uuid(previous,"containerId");
        if (remove && input.containerId()!=null) throw invalid("Choose a container or remove it");
        UUID selected=remove?null:input.containerId()==null?prior:input.containerId();
        if (selected==null && prior==null) return;
        var p=params(scope,"id",tripId,"container",selected);
        if (Objects.equals(prior,selected)) {
            validateContainer(input.trailerId(),uuid(previous,"containerTrailerId"),equipment,string(previous,"containerType"),
                weight,amount(previous,"containerPayloadTonnes"));
            return;
        }
        MasterCatalog.Entry entry=selected==null?null:masterCatalog.requireActive(scope.tenantId(),scope.branchId(),selected,"CONTAINER");
        JsonNode details=entry==null?null:entry.details();
        String assignment=details==null?null:details.path("trailerId").asText(null);
        UUID trailer=assignment==null||assignment.isBlank()?null:UUID.fromString(assignment);
        String type=details==null?null:details.path("containerType").asText();
        BigDecimal payload=details==null||!details.hasNonNull("maxPayloadTonnes")?null:details.path("maxPayloadTonnes").decimalValue();
        if (entry!=null) validateContainer(input.trailerId(),trailer,equipment,type,weight,payload);
        named.update("""
            UPDATE transport_trips SET container_id=:container,container_code=:code,container_name=:name,container_version=:version,
                container_size_ft=:size,container_type=:type,container_tare_tonnes=:tare,container_payload_tonnes=:payload,
                container_trailer_id=:assignedTrailer
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """,p.addValue("code",entry==null?null:entry.code()).addValue("name",entry==null?null:entry.name())
                .addValue("version",entry==null?null:entry.version()).addValue("size",details==null?null:details.path("sizeFt").intValue())
                .addValue("type",type).addValue("tare",details==null?null:details.path("tareTonnes").decimalValue())
                .addValue("payload",payload).addValue("assignedTrailer",trailer));
    }

    private static void validateContainer(UUID tripTrailer,UUID assignedTrailer,String equipment,String containerType,
            BigDecimal weight,BigDecimal payload) {
        if (assignedTrailer!=null&&!assignedTrailer.equals(tripTrailer)) throw invalid("Use the trailer assigned to this container");
        if ("REEFER".equals(equipment)&&!"REEFER".equals(containerType)) throw invalid("Select a refrigerated container for this trip");
        if (payload!=null&&payload.signum()>0&&weight.compareTo(payload)>0) throw invalid("Trip weight exceeds container capacity");
    }

    @Transactional
    public Map<String, Object> saveRoute(TransportScope scope, UUID tripId, RouteInput input) {
        store.lockBranch(scope);
        requireEditable(store.tripHeader(scope, tripId));
        if (input.emptyKm() != null && input.emptyKm().compareTo(input.distanceKm()) > 0) {
            throw invalid("Empty distance cannot exceed total route distance");
        }
        clearRouteGeometry(scope,tripId);
        jdbc.update("""
            INSERT INTO transport_routes (tenant_id,branch_id,trip_id,route_name,distance_km,duration_minutes,tolls,fuel,empty_km,objective)
            VALUES (?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT (tenant_id,branch_id,trip_id) DO UPDATE SET
                route_name=excluded.route_name,distance_km=excluded.distance_km,duration_minutes=excluded.duration_minutes,
                tolls=excluded.tolls,fuel=excluded.fuel,empty_km=excluded.empty_km,objective=excluded.objective
            """, scope.tenantId(), scope.branchId(), tripId, input.routeName().strip(), input.distanceKm(),
            input.durationMinutes(), input.tolls(), input.fuel(), input.emptyKm(), clean(input.objective()));
        jdbc.update("""
            UPDATE transport_trips SET estimated_fuel=?, estimated_tolls=?, updated_at=now()
            WHERE tenant_id=? AND branch_id=? AND id=?
            """, input.fuel(), input.tolls(), scope.tenantId(), scope.branchId(), tripId);
        requireScheduled(scope, bookings.window(scope, tripId, null, null));
        store.event(scope, tripId, null, "ROUTE_SELECTED", input.routeName().strip(), store.localNow(scope), null);
        store.audit(scope, "trip.route_selected", "transport_trip", tripId);
        return trip(scope, tripId);
    }

    private void clearRouteGeometry(TransportScope scope,UUID tripId) {
        jdbc.update("DELETE FROM transport_route_geometries WHERE tenant_id=? AND branch_id=? AND trip_id=?",
            scope.tenantId(),scope.branchId(),tripId);
    }

    void requireReady(TransportScope scope, UUID tripId) {
        Map<String, Object> trip = store.tripHeader(scope, tripId);
        List<Map<String, Object>> orders = store.linkedOrders(scope, tripId);
        List<Map<String, Object>> stops = store.stops(scope, tripId);
        LocalDateTime dispatch = timestamp(trip, "plannedDispatchAt");
        if (orders.isEmpty() || stops.size() < 2 || dispatch == null) {
            throw invalid("A planned trip needs at least one order, two stops and a dispatch time");
        }
        if (trip.get("vehicleId") == null || trip.get("driverId") == null) {
            throw invalid("Assign a vehicle and primary driver before planning or dispatch");
        }
        requireScheduled(scope, bookings.window(scope, tripId, null, null));
        LocalDate validationDate = dispatch.toLocalDate();
        LocalDate today = store.localNow(scope).toLocalDate();
        if (validationDate.isBefore(today)) {
            validationDate = today;
        }
        var handoff = store.executionLane(scope, tripId);
        checkStops(orders, stops, dispatch, handoff);
        Map<String, Object> vehicle = catalog.resource(scope, uuid(trip, "vehicleId"), "VEHICLE");
        Map<String, Object> trailer = catalog.resource(scope, uuid(trip, "trailerId"), "TRAILER");
        Map<String, Object> driver = catalog.resource(scope, uuid(trip, "driverId"), "DRIVER");
        Map<String, Object> helper = catalog.resource(scope, uuid(trip, "helperId"), "DRIVER");
        checkResourceReady(vehicle, validationDate, "Vehicle", false);
        checkResourceReady(trailer, validationDate, "Trailer", false);
        checkResourceReady(driver, validationDate, "Driver", true);
        checkResourceReady(helper, validationDate, "Co-driver", true);
        String equipment = string(trip, "equipment");
        checkMatch(equipment, vehicle, "vehicle");
        checkMatch(equipment, trailer, "trailer");
        UUID container=uuid(trip,"containerId");
        if (container!=null) {
            masterCatalog.requireActive(scope.tenantId(),scope.branchId(),container,"CONTAINER");
            validateContainer(uuid(trip,"trailerId"),uuid(trip,"containerTrailerId"),equipment,string(trip,"containerType"),
                amount(trip,"weightTonnes"),amount(trip,"containerPayloadTonnes"));
        }
        BigDecimal capacity = minimumPositive(null, amount(vehicle, "capacityTonnes"));
        if (trailer != null) {
            capacity = minimumPositive(capacity, amount(trailer, "capacityTonnes"));
        }
        if (trip.get("loadId") != null) {
            var load = store.load(scope, uuid(trip, "loadId"));
            capacity = minimumPositive(capacity, amount(load, "capacityTonnes"));
        }
        if (capacity == null) {
            capacity = standardCapacity(equipment);
        }
        if (amount(trip, "weightTonnes").compareTo(capacity) > 0) {
            throw invalid("Trip weight exceeds vehicle or trailer capacity");
        }
        checkCapacityPallets(orders, handoff, vehicle);
        checkCapacityPallets(orders, handoff, trailer);
    }

    void requireBookingWindow(TransportScope scope, UUID tripId, LocalDateTime dispatchedAt, LocalDateTime eta) {
        requireScheduled(scope, bookings.window(scope, tripId, dispatchedAt, eta));
    }

    private void requireScheduled(TransportScope scope, TransportBookings.Booking booking) {
        if (booking.startsAt() == null) return;
        bookings.requireNoOverlap(scope, booking);
        requireDriverAvailable(scope, booking.driverId(), booking.startsAt(), booking.endsAt());
        requireDriverAvailable(scope, booking.helperId(), booking.startsAt(), booking.endsAt());
    }

    private void requireDriverAvailable(TransportScope scope, UUID driverId, LocalDateTime from, LocalDateTime until) {
        if (driverId != null) availability.requireAvailable(scope.tenantId(), scope.branchId(), driverId, from, until);
    }

    void requireReplacementReady(TransportScope scope, Map<String, Object> trip, ReassignInput request) {
        LocalDateTime now = store.localNow(scope);
        LocalDate day = now.toLocalDate();
        UUID tripId = uuid(trip, "id");
        boolean driverChanges = !request.driverId().equals(uuid(trip, "driverId"));
        boolean vehicleChanges = !request.vehicleId().equals(uuid(trip, "vehicleId"));
        var vehicle = catalog.resource(scope, request.vehicleId(), "VEHICLE");
        var driver = catalog.resource(scope, request.driverId(), "DRIVER");
        var booking = bookings.window(scope, tripId, null, null);
        LocalDateTime end = booking.endsAt();
        bookings.requireNoOverlap(scope, new TransportBookings.Booking(tripId, booking.reference(), booking.status(),
            vehicleChanges ? request.vehicleId() : null, null, driverChanges ? request.driverId() : null, null, null, now, end));
        if (driverChanges) requireDriverAvailable(scope, request.driverId(), now, end);
        if (driverChanges) {
            checkResourceReady(driver, day, "Replacement driver", true);
        }
        if (vehicleChanges) {
            checkResourceReady(vehicle, day, "Replacement vehicle", false);
            String equipment = string(trip, "equipment");
            checkMatch(equipment, vehicle, "replacement vehicle");
            BigDecimal capacity = minimumPositive(null, amount(vehicle, "capacityTonnes"));
            if (capacity == null) capacity = standardCapacity(equipment);
            if (amount(trip, "weightTonnes").compareTo(capacity) > 0) {
                throw invalid("Replacement vehicle cannot carry the planned trip weight");
            }
            checkCapacityPallets(store.linkedOrders(scope, tripId), store.executionLane(scope, tripId), vehicle);
        }
        if (request.driverId().equals(uuid(trip, "helperId"))) {
            throw invalid("Replacement driver must differ from the assigned co-driver");
        }
    }

    void releaseOrders(TransportScope scope, UUID tripId, UUID loadId) {
        jdbc.update("""
            UPDATE transport_orders SET trip_id=NULL,
                status=CASE WHEN load_id IS NULL THEN 'BOOKED' ELSE 'PLANNED' END,updated_at=now()
            WHERE tenant_id=? AND branch_id=? AND trip_id=?
            """, scope.tenantId(), scope.branchId(), tripId);
        if (loadId != null) {
            jdbc.update("""
                UPDATE transport_loads SET status='PLANNED' WHERE tenant_id=? AND branch_id=? AND id=?
                """, scope.tenantId(), scope.branchId(), loadId);
        }
    }

    private void linkOrders(TransportScope scope, UUID tripId, UUID loadId, List<UUID> orderIds) {
        if (loadId != null) {
            jdbc.update("UPDATE transport_loads SET status='ASSIGNED' WHERE tenant_id=? AND branch_id=? AND id=?",
                scope.tenantId(), scope.branchId(), loadId);
        }
        for (UUID orderId : orderIds) {
            jdbc.update("INSERT INTO transport_trip_orders (tenant_id,branch_id,trip_id,order_id) VALUES (?,?,?,?)",
                scope.tenantId(), scope.branchId(), tripId, orderId);
            jdbc.update("""
                UPDATE transport_orders SET trip_id=?,status='PLANNED',updated_at=now()
                WHERE tenant_id=? AND branch_id=? AND id=?
                """, tripId, scope.tenantId(), scope.branchId(), orderId);
        }
    }

    private void saveStops(TransportScope scope, UUID tripId, List<StopInput> stops,List<Map<String,Object>> orders) {
        for (int i = 0; i < stops.size(); i++) {
            StopInput stop = stops.get(i);
            String location=stop.location().strip();
            String key=switch (stop.type()) {
                case "PICKUP" -> "pickupLocation";
                case "DELIVERY" -> "deliveryLocation";
                default -> "";
            };
            var snapshots=orders.stream().map(order->order.get("masterSnapshot"))
                .filter(JsonNode.class::isInstance).map(JsonNode.class::cast).map(node->node.path(key))
                .filter(node->node.hasNonNull("id") && location.equalsIgnoreCase(node.path("name").asText("")))
                .distinct().toList();
            JsonNode saved=snapshots.size()==1?snapshots.getFirst():null;
            UUID site=stop.locationId();
            if (site==null&&saved!=null) site=UUID.fromString(saved.path("id").asText());
            if (site!=null && (saved==null || !site.toString().equals(saved.path("id").asText())))
                saved=TransportMasterDefaults.json(TransportMasterDefaults.snapshot(masters.active(scope,site,"LOCATION")));
            String defaultContact=saved==null?null:TransportMasterDefaults.field(saved,"contactName");
            String defaultInstructions=saved==null?null:TransportMasterDefaults.field(saved,"dockInstructions");
            int defaultDwell=saved==null?0:saved.path("details").path("dwellMinutes").asInt(0);
            jdbc.update("""
                INSERT INTO transport_stops (tenant_id,branch_id,trip_id,sequence,type,location,appointment_at,
                    dwell_minutes,load_action,quantity,contact,instructions,location_id,location_snapshot)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,cast(? AS jsonb))
                """, scope.tenantId(), scope.branchId(), tripId, i + 1, stop.type(),
                saved==null?location:saved.path("name").asText(location),stop.appointmentAt(),
                Objects.requireNonNullElse(stop.dwellMinutes(),defaultDwell), clean(stop.loadAction()),
                stop.quantity(),clean(stop.contact())==null?defaultContact:clean(stop.contact()),
                clean(stop.instructions())==null?defaultInstructions:clean(stop.instructions()),site,saved==null?null:saved.toString());
        }
    }

    private List<UUID> orderIds(TransportScope scope, UUID tripId, TripInput request, Map<String, Object> load) {
        List<UUID> selected = request.orderIds() == null ? List.of() : request.orderIds();
        if (load == null) {
            return selected;
        }
        UUID assignedTrip = uuid(load, "tripId");
        if (!"PLANNED".equals(load.get("status")) && (assignedTrip == null || !assignedTrip.equals(tripId))) {
            throw conflict("This load is no longer available for trip planning");
        }
        List<UUID> linked = store.rows(scope, """
            SELECT order_id FROM transport_load_orders WHERE tenant_id=? AND branch_id=? AND load_id=? ORDER BY order_id
            """, request.loadId()).stream().map(row -> uuid(row, "orderId")).toList();
        if (!selected.isEmpty() && (selected.size() != linked.size() || !new HashSet<>(selected).equals(new HashSet<>(linked)))) {
            throw invalid("A trip created from a load must use all orders in that load");
        }
        return linked;
    }

    private static void ensureOrdersAvailable(List<Map<String, Object>> orders, UUID tripId, UUID loadId) {
        for (Map<String, Object> order : orders) {
            UUID assignedTrip = uuid(order, "tripId");
            UUID assignedLoad = uuid(order, "loadId");
            if (!Set.of("BOOKED", "PLANNED").contains(order.get("status")) ||
                    (assignedTrip != null && !assignedTrip.equals(tripId)) || !Objects.equals(assignedLoad, loadId)) {
                throw conflict(order.get("reference") + " is assigned to another load or trip, or is not booked");
            }
        }
    }

    private static void checkCapacityPallets(List<Map<String, Object>> orders, Map<String, Object> handoff, Map<String, Object> resource) {
        if (handoff == null || orders.isEmpty()) {
            checkPallets(orders, resource);
        } else {
            var residual = new java.util.LinkedHashMap<>(orders.getFirst());
            residual.put("quantity", amount(handoff, "quantity"));
            checkPallets(List.of(residual), resource);
        }
    }

    private static void checkStops(List<Map<String, Object>> orders, List<Map<String, Object>> stops, LocalDateTime dispatch,
            Map<String, Object> handoff) {
        LocalDateTime previous = dispatch;
        for (Map<String, Object> stop : stops) {
            LocalDateTime appointment = timestamp(stop, "appointmentAt");
            if (appointment == null) {
                continue;
            }
            if (appointment.isBefore(previous)) {
                throw invalid("Stop appointments must follow the dispatch time and stop sequence");
            }
            previous = appointment;
        }
        for (Map<String, Object> order : orders) {
            String pickup = string(handoff == null ? order : handoff, "pickupLocation");
            String delivery = string(handoff == null ? order : handoff, "deliveryLocation");
            boolean pickupFound = false;
            boolean deliveryFound = false;
            for (Map<String, Object> stop : stops) {
                if (isStop(stop, "PICKUP", pickup)) {
                    LocalDateTime appointment = timestamp(stop, "appointmentAt");
                    if (handoff == null && appointment != null && appointment.isBefore(timestamp(order, "pickupAt"))) {
                        continue;
                    }
                    pickupFound = true;
                }
                if (pickupFound && isStop(stop, "DELIVERY", delivery)) {
                    LocalDateTime appointment = timestamp(stop, "appointmentAt");
                    LocalDateTime deadline = timestamp(order, "deliveryAt");
                    if (handoff != null || appointment == null || deadline == null || !appointment.isAfter(deadline)) {
                        deliveryFound = true;
                        break;
                    }
                }
            }
            if (!pickupFound || !deliveryFound) {
                throw invalid(order.get("reference") + " needs a matching pickup followed by delivery within its schedule");
            }
        }
    }

    static boolean isStop(Map<String, Object> stop, String type, String location) {
        return type.equals(stop.get("type")) && location.equalsIgnoreCase(string(stop, "location"));
    }

    private static void checkResourceReady(Map<String, Object> resource, LocalDate date, String label, boolean requireExpiry) {
        if (resource == null) {
            return;
        }
        if (!"AVAILABLE".equals(resource.get("availability"))) {
            String reason = switch (string(resource, "readinessReason")) {
                case "WORK_ORDER" -> " is held by an open workshop job";
                case "TYRE" -> " has a road tyre requiring repair or removal";
                case "EXPIRY", "COMPLIANCE" -> " has an expired credential or unresolved compliance hold";
                default -> " is busy or unavailable";
            };
            throw conflict(label + reason);
        }
        LocalDate expiry = (LocalDate) resource.get("expiryDate");
        if (expiry == null && requireExpiry) {
            throw invalid(label + " needs a licence expiry date");
        }
        if (expiry != null && expiry.isBefore(date)) {
            throw invalid(label + " has an expired licence or permit for the dispatch date");
        }
        LocalDate insuranceExpiry = (LocalDate) resource.get("insuranceExpiry");
        if (insuranceExpiry != null && insuranceExpiry.isBefore(date)) {
            throw invalid(label + " has expired insurance for the dispatch date");
        }
        LocalDate blockingDueOn = (LocalDate) resource.get("blockingDueOn");
        if (blockingDueOn != null && !blockingDueOn.isAfter(date)) {
            throw invalid(label + " has a blocking compliance requirement for the dispatch date");
        }
    }

    private static void requireEditable(Map<String, Object> trip) {
        if (!PRE_DISPATCH.contains(trip.get("status"))) {
            throw conflict("Only draft or planned trips can be edited");
        }
    }

    private static BigDecimal zero(BigDecimal value) {
        return Objects.requireNonNullElse(value, BigDecimal.ZERO);
    }
}
