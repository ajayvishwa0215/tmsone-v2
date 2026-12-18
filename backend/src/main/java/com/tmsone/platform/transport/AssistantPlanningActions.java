package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportCatalog.conflict;
import static com.tmsone.platform.transport.TransportCatalog.invalid;
import static com.tmsone.platform.transport.TransportStore.string;
import static com.tmsone.platform.transport.TransportStore.timestamp;
import static com.tmsone.platform.transport.TransportStore.uuid;

import com.tmsone.platform.assistant.AssistantDraftAction;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
class AssistantPlanningActions implements AssistantDraftAction {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int SEARCH_LIMIT = 100;
    private static final int SPEED_KMH = 65;
    private static final double ROAD_FACTOR = 1.25;
    private static final int DEFAULT_SHIFT_MINUTES = 540;
    private static final int BREAK_MINUTES = 45;

    private record LoadInput(@NotNull @Size(min = 2, max = 20) List<@NotNull UUID> orderIds,
                             @NotNull @Min(0) @Max(120) Integer pickupTolerance,
                             @NotNull @Min(1) @Max(1440) Integer travelMinutes, UUID vehicleId) {
        LtlPlanningController.Input planningInput() {
            return new LtlPlanningController.Input(orderIds, pickupTolerance, travelMinutes);
        }
    }

    private record RouteInput(@NotNull UUID tripId, LocalDateTime departure,
                              @Size(max = 9) List<@NotNull @Valid StopPoint> points) { }

    private record StopPoint(@NotNull UUID id, @NotNull @DecimalMin("-90") @DecimalMax("90") Double latitude,
                             @NotNull @DecimalMin("-180") @DecimalMax("180") Double longitude) { }

    private record Waypoint(UUID id, String location, double latitude, double longitude, String source) { }
    private record MissingStop(UUID id, String location) { }
    private record Landmark(Pattern names, double latitude, double longitude) {
        Landmark(String names, double latitude, double longitude) {
            this(Pattern.compile(names, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE), latitude, longitude);
        }
    }

    private static final List<Landmark> UAE_LANDMARKS = List.of(
        new Landmark("jebel ali|جبل علي", 25.01, 55.08),
        new Landmark("al ain|العين", 24.21, 55.74),
        new Landmark("sharjah|الشارقة", 25.35, 55.42),
        new Landmark("abu dhabi|أبوظبي|أبو ظبي", 24.46, 54.38),
        new Landmark("fujairah|الفجيرة", 25.12, 56.33),
        new Landmark("ruwais|الرويس", 24.11, 52.73),
        new Landmark("dubai south|دبي الجنوب", 24.91, 55.16),
        new Landmark("dubai|دبي", 25.20, 55.27),
        new Landmark("hatta|حتا", 24.81, 56.11),
        new Landmark("ajman|عجمان", 25.41, 55.45),
        new Landmark("ras al khaimah|رأس الخيمة", 25.78, 55.94));

    private final TransportStore store;
    private final LtlPlanning ltl;
    private final LinehaulPlanning linehaul;
    private final TenantAccess access;
    private final Validator validator;

    AssistantPlanningActions(TransportStore store, LtlPlanning ltl, LinehaulPlanning linehaul,
                             TenantAccess access, Validator validator) {
        this.store = store;
        this.ltl = ltl;
        this.linehaul = linehaul;
        this.access = access;
        this.validator = validator;
    }

    @Override
    public boolean supports(Kind kind) {
        return kind == Kind.LOAD_CONSOLIDATION || kind == Kind.ROUTE_PREVIEW;
    }

    @Override
    public Map<String, List<Option>> options(Context context, Kind kind, String reference) {
        var scope = scope(context);
        String search = reference == null ? "" : reference.strip();
        return switch (kind) {
            case LOAD_CONSOLIDATION -> Map.of("orders", choices(store.rows(scope, """
                SELECT o.id,o.reference,concat(o.pickup_location,' → ',o.delivery_location) AS label
                FROM transport_orders o JOIN branches b ON (b.tenant_id,b.id)=(o.tenant_id,o.branch_id)
                WHERE o.tenant_id=? AND o.branch_id=? AND o.status='BOOKED'
                  AND o.load_id IS NULL AND o.trip_id IS NULL AND o.pickup_at>now() AT TIME ZONE b.timezone
                  AND o.service_type IN ('PART_LOAD','STANDARD','MULTI_DROP','PRIMARY','SECONDARY','LAST_MILE','INTER_BRANCH')
                  AND strpos(lower(concat_ws(' ',o.reference,o.pickup_location,o.delivery_location)),lower(?))>0
                ORDER BY o.pickup_at,o.reference LIMIT ?
                """, search, SEARCH_LIMIT)));
            case ROUTE_PREVIEW -> Map.of("trips", choices(store.rows(scope, """
                SELECT t.id,t.reference,concat(s.locations[1],' → ',s.locations[cardinality(s.locations)]) AS label
                FROM transport_trips t JOIN LATERAL (
                    SELECT array_agg(location ORDER BY sequence) AS locations FROM transport_stops
                    WHERE (tenant_id,branch_id,trip_id)=(t.tenant_id,t.branch_id,t.id)
                    HAVING count(*) BETWEEN 2 AND 9 AND bool_and(status='PENDING')
                ) s ON true
                WHERE t.tenant_id=? AND t.branch_id=? AND t.status IN ('DRAFT','PLANNED')
                  AND strpos(lower(concat_ws(' ',t.reference,array_to_string(s.locations,' '))),lower(?))>0
                ORDER BY t.planned_dispatch_at NULLS LAST,t.created_at DESC,t.reference LIMIT ?
                """, search, SEARCH_LIMIT)));
            default -> throw invalid("Unsupported planning action");
        };
    }

    private static List<Option> choices(List<Map<String, Object>> rows) {
        return rows.stream().map(row -> new Option(row.get("id").toString(), string(row, "reference"), string(row, "label"))).toList();
    }

    @Override
    public Review preview(Context context, Kind kind, JsonNode input) {
        var scope = scope(context);
        return switch (kind) {
            case LOAD_CONSOLIDATION -> previewLoad(scope, parse(input, LoadInput.class));
            case ROUTE_PREVIEW -> previewRoute(scope, parse(input, RouteInput.class));
            default -> throw invalid("Unsupported planning action");
        };
    }

    private Review previewLoad(TransportScope scope, LoadInput request) {
        var plan = ltl.preview(scope, request.planningInput());
        var blockers = new ArrayList<>(plan.blockers());
        UUID vehicle = request.vehicleId();
        if (vehicle == null && !plan.vehicles().isEmpty()) vehicle = plan.vehicles().getFirst().id();
        if (request.vehicleId() != null && plan.vehicles().stream().noneMatch(option -> option.id().equals(request.vehicleId()))) {
            blockers.add("VEHICLE_NOT_AVAILABLE_FOR_LOAD");
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("references", plan.references());
        details.put("origin", plan.origin());
        details.put("destination", plan.destination());
        details.put("latestPickup", plan.latestPickup());
        details.put("estimatedDelivery", plan.estimatedDelivery());
        details.put("weight", plan.weight());
        details.put("pallets", plan.pallets());
        details.put("vehicles", plan.vehicles());
        details.put("blockers", List.copyOf(blockers));
        details.put("fingerprint", plan.fingerprint());
        if (vehicle != null) details.put("vehicleId", vehicle.toString());
        return new Review(String.join(", ", plan.references()), details);
    }

    private Review previewRoute(TransportScope scope, RouteInput request) {
        var trip = store.tripHeader(scope, request.tripId());
        var stops = store.stops(scope, request.tripId());
        if (!Set.of("DRAFT", "PLANNED").contains(string(trip, "status")) || stops.size() < 2 || stops.size() > 9
                || stops.stream().anyMatch(stop -> !"PENDING".equals(stop.get("status")))) {
            throw conflict("Choose a pre-dispatch trip with two to nine pending stops");
        }
        LocalDateTime departure = request.departure() == null ? timestamp(trip, "plannedDispatchAt") : request.departure();
        var supplied = suppliedPoints(request.points(), stops);
        List<Waypoint> waypoints = new ArrayList<>();
        List<MissingStop> missing = new ArrayList<>();
        List<LinehaulController.Point> points = new ArrayList<>();
        for (var stop : stops) {
            UUID id = uuid(stop, "id");
            var waypoint = waypoint(stop, supplied.get(id));
            if (waypoint == null) {
                missing.add(new MissingStop(id, string(stop, "location")));
                continue;
            }
            waypoints.add(waypoint);
            points.add(linehaulPoint(stop, waypoint, departure));
        }
        List<String> blockers = new ArrayList<>();
        if (departure == null) blockers.add("DEPARTURE_REQUIRED");
        if (!missing.isEmpty()) blockers.add("MISSING_COORDINATES");
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("waypoints", waypoints);
        details.put("missingStops", missing);
        if (departure != null) details.put("departure", departure);
        if (blockers.isEmpty()) {
            int shift = shiftMinutes(scope, uuid(trip, "driverId"));
            var input = new LinehaulController.Input(departure, SPEED_KMH, ROAD_FACTOR, shift, BREAK_MINUTES, 1, 1, points, null);
            var result = linehaul.preview(scope, request.tripId(), input);
            details.put("speed", SPEED_KMH);
            details.put("roadFactor", ROAD_FACTOR);
            details.put("shiftMinutes", shift);
            details.put("breakMinutes", BREAK_MINUTES);
            if (result.baseline() != null) details.put("baseline", result.baseline());
            if (result.proposal() != null) details.put("proposal", result.proposal());
            details.put("fingerprint", result.fingerprint());
            blockers.addAll(result.blockers());
        }
        details.put("blockers", List.copyOf(blockers));
        return new Review(string(trip, "reference"), details);
    }

    private static Map<UUID, StopPoint> suppliedPoints(List<StopPoint> points, List<Map<String, Object>> stops) {
        var supplied = new HashMap<UUID, StopPoint>();
        if (points == null) return supplied;
        for (var point : points) {
            if (!Double.isFinite(point.latitude()) || !Double.isFinite(point.longitude())
                    || stops.stream().noneMatch(stop -> point.id().equals(stop.get("id")))
                    || supplied.putIfAbsent(point.id(), point) != null) {
                throw invalid("Enter a valid coordinate pair for each selected trip stop");
            }
        }
        return supplied;
    }

    private static Waypoint waypoint(Map<String, Object> stop, StopPoint override) {
        UUID id = uuid(stop, "id");
        String location = string(stop, "location");
        if (override != null) return new Waypoint(id, location, override.latitude(), override.longitude(), "PROVIDED");
        if (stop.get("locationSnapshot") instanceof JsonNode snapshot) {
            double lat = snapshot.path("details").path("latitude").asDouble(Double.NaN);
            double lon = snapshot.path("details").path("longitude").asDouble(Double.NaN);
            if (Math.abs(lat) <= 90 && Math.abs(lon) <= 180) return new Waypoint(id, location, lat, lon, "MASTER");
        }
        return UAE_LANDMARKS.stream().filter(place -> place.names().matcher(location).find()).findFirst()
            .map(place -> new Waypoint(id, location, place.latitude(), place.longitude(), "ESTIMATE")).orElse(null);
    }

    private static LinehaulController.Point linehaulPoint(Map<String, Object> stop, Waypoint waypoint, LocalDateTime departure) {
        LocalDateTime appointment = timestamp(stop, "appointmentAt");
        LocalDateTime opens = appointment;
        LocalDateTime closes = appointment;
        if (appointment == null && departure != null && stop.get("locationSnapshot") instanceof JsonNode snapshot) {
            String from = TransportMasterDefaults.field(snapshot, "operatingFrom");
            String to = TransportMasterDefaults.field(snapshot, "operatingTo");
            if (from != null && to != null) {
                opens = departure.toLocalDate().atTime(LocalTime.parse(from));
                closes = departure.toLocalDate().atTime(LocalTime.parse(to));
                if (closes.isBefore(opens)) closes = closes.plusDays(1);
            }
        }
        return new LinehaulController.Point(waypoint.id(), waypoint.latitude(), waypoint.longitude(), opens, closes, appointment != null);
    }

    private int shiftMinutes(TransportScope scope, UUID driverId) {
        if (driverId == null) return DEFAULT_SHIFT_MINUTES;
        var driver = store.first(scope, """
            SELECT shift_start::text,shift_end::text FROM transport_resources
            WHERE tenant_id=? AND branch_id=? AND id=? AND kind='DRIVER'
            """, driverId);
        if (driver == null || driver.get("shiftStart") == null || driver.get("shiftEnd") == null) return DEFAULT_SHIFT_MINUTES;
        var start = LocalTime.parse(string(driver, "shiftStart"));
        var end = LocalTime.parse(string(driver, "shiftEnd"));
        int minutes = Math.floorMod(ChronoUnit.MINUTES.between(start, end), 1440);
        return minutes >= 15 ? minutes : DEFAULT_SHIFT_MINUTES;
    }

    @Override
    public Result apply(Context context, Kind kind, JsonNode input, Review review, UUID requestId) {
        var scope = scope(context);
        if (!(review.details().get("blockers") instanceof List<?> blockers) || !blockers.isEmpty()) {
            throw conflict("Resolve the planning checks before approval");
        }
        return switch (kind) {
            case LOAD_CONSOLIDATION -> {
                access.requireBranchPermission(context.user(), context.tenantId(), context.branchId(), "transport.create");
                var request = parse(input, LoadInput.class);
                var load = ltl.apply(scope, new LtlPlanningController.Commit(request.planningInput(), requestId,
                    string(review.details(), "fingerprint"), UUID.fromString(string(review.details(), "vehicleId"))));
                yield new Result(string(load, "reference"), "Loads & Planning", uuid(load, "id"));
            }
            case ROUTE_PREVIEW -> new Result(review.reference(), "Route Optimization", parse(input, RouteInput.class).tripId());
            default -> throw invalid("Unsupported planning action");
        };
    }

    private TransportScope scope(Context context) {
        access.requireBranchPermission(context.user(), context.tenantId(), context.branchId(), "transport.view");
        return new TransportScope(context.tenantId(), context.branchId(), context.user().id());
    }

    private <T> T parse(JsonNode input, Class<T> type) {
        if (input == null || !input.isObject()) throw invalid("Enter the planning details");
        T request;
        try {
            request = JSON.treeToValue(input, type);
        } catch (IllegalArgumentException | tools.jackson.core.JacksonException invalidInput) {
            throw invalid("Check the planning details and their format");
        }
        var violations = validator.validate(request);
        if (!violations.isEmpty()) {
            var violation = violations.iterator().next();
            throw invalid(violation.getPropertyPath() + " " + violation.getMessage());
        }
        return request;
    }
}
