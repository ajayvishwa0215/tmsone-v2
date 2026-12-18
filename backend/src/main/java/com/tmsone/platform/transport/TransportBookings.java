package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportStore.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TransportBookings {
    private static final int DEFAULT_MINUTES = 120;
    private static final Set<String> ACTIVE = Set.of("DISPATCHED", "IN_TRANSIT", "DELAYED", "DELIVERED");
    private static final String TRIP_WINDOWS = """
        SELECT t.id,t.reference,t.status,t.vehicle_id,t.trailer_id,t.driver_id,t.helper_id,t.container_id,
            t.planned_dispatch_at,t.latest_eta,r.duration_minutes,
            (SELECT max(s.appointment_at + make_interval(mins=>s.dwell_minutes))
             FROM transport_stops s WHERE (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id)) AS last_appointment,
            (SELECT min(e.occurred_at) FROM transport_events e WHERE (e.tenant_id,e.branch_id,e.trip_id)=(t.tenant_id,t.branch_id,t.id)
                AND e.event_type IN ('DISPATCHED','DEPARTED')) AS actual_start,
            (SELECT coalesce(max(e.occurred_at) FILTER (WHERE e.event_type='DELIVERED'),max(e.occurred_at))
             FROM transport_events e WHERE (e.tenant_id,e.branch_id,e.trip_id)=(t.tenant_id,t.branch_id,t.id)
                AND e.event_type IN ('CLOSED','DELIVERED')) AS actual_end
        FROM transport_trips t LEFT JOIN transport_routes r
          ON (r.tenant_id,r.branch_id,r.trip_id)=(t.tenant_id,t.branch_id,t.id)
        WHERE t.tenant_id=? AND t.branch_id=?
        """;
    private static final String RESERVED = """
        (t.status IN ('PLANNED','DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED')
         OR t.status='DRAFT' AND t.planned_dispatch_at IS NOT NULL)
        """;
    private static final String HAS_RESOURCES = """
        AND (t.vehicle_id IS NOT NULL OR t.trailer_id IS NOT NULL OR t.driver_id IS NOT NULL
          OR t.helper_id IS NOT NULL OR t.container_id IS NOT NULL)
        """;
    private static final String ORDERED = " ORDER BY planned_dispatch_at NULLS FIRST,reference,id";
    private static final String ASSIGNMENT_RANGE = """
        ) trip_windows
        WHERE coalesce(actual_start,planned_dispatch_at) < ? AND (status<>'CLOSED' OR
            CASE WHEN actual_end > coalesce(actual_start,planned_dispatch_at) THEN actual_end
            ELSE greatest(latest_eta,last_appointment,coalesce(actual_start,planned_dispatch_at) +
                make_interval(mins=>greatest(coalesce(duration_minutes,0),?))) END > ?)
        """;
    private final TransportStore store;

    TransportBookings(TransportStore store) {
        this.store = store;
    }

    public List<Booking> reservations(UUID tenantId, UUID branchId) {
        return reservations(new TransportScope(tenantId, branchId, null));
    }

    List<Booking> reservations(TransportScope scope) {
        var now = store.localNow(scope);
        return store.rows(scope, TRIP_WINDOWS + " AND " + RESERVED + HAS_RESOURCES + ORDERED).stream()
            .map(row -> window(row, now, null, null)).toList();
    }

    public List<Booking> assignments(UUID tenantId, UUID branchId, LocalDateTime from, LocalDateTime until) {
        var scope = new TransportScope(tenantId, branchId, null);
        var now = store.localNow(scope);
        var trips = store.rows(scope, "SELECT * FROM (" + TRIP_WINDOWS + " AND (" + RESERVED + " OR t.status='CLOSED') "
            + HAS_RESOURCES + ASSIGNMENT_RANGE + ORDERED, until, DEFAULT_MINUTES, from).stream()
            .map(row -> window(row, now, null, null))
            .filter(booking -> booking.overlaps(from, until)).toList();
        if (trips.isEmpty()) return List.of();
        var changes = assignmentChanges(scope, trips, from);
        var assignments = new ArrayList<Booking>();
        for (var trip : trips) {
            var start = latest(from, trip.startsAt());
            for (var change : changes.getOrDefault(trip.tripId(), List.of())) {
                var end = earlier(trip.endsAt(), change.at());
                if (end.isAfter(start)) assignments.add(trip.segment(change.vehicleId(), change.driverId(), start, end));
                start = latest(start, change.at());
            }
            if (trip.endsAt().isAfter(start)) assignments.add(trip.segment(trip.vehicleId(), trip.driverId(), start, trip.endsAt()));
        }
        return assignments.stream().filter(booking -> booking.overlaps(from, until)).toList();
    }

    private Map<UUID,List<AssignmentChange>> assignmentChanges(TransportScope scope, List<Booking> trips, LocalDateTime from) {
        String tripIds = trips.stream().map(Booking::tripId).map(UUID::toString).collect(Collectors.joining(",", "{", "}"));
        var changes = new HashMap<UUID,List<AssignmentChange>>();
        for (var row : store.rows(scope, """
            SELECT c.trip_id,c.old_vehicle_id,c.old_driver_id,c.created_at AT TIME ZONE b.timezone AS changed_at
            FROM transport_assignment_changes c JOIN branches b ON (b.tenant_id,b.id)=(c.tenant_id,c.branch_id)
            WHERE c.tenant_id=? AND c.branch_id=? AND c.trip_id=ANY(CAST(? AS uuid[]))
              AND c.created_at > (CAST(? AS timestamp) AT TIME ZONE b.timezone)
            ORDER BY c.created_at,c.id
            """, tripIds, from)) {
            changes.computeIfAbsent(uuid(row,"tripId"), id -> new ArrayList<>())
                .add(new AssignmentChange(uuid(row,"oldVehicleId"), uuid(row,"oldDriverId"), timestamp(row,"changedAt")));
        }
        return changes;
    }

    Booking window(TransportScope scope, UUID tripId, LocalDateTime startOverride, LocalDateTime etaOverride) {
        return window(store.require(scope, TRIP_WINDOWS + " AND t.id=?", "Trip", tripId),
            store.localNow(scope), startOverride, etaOverride);
    }

    private static Booking window(Map<String,Object> row, LocalDateTime now, LocalDateTime startOverride,
            LocalDateTime etaOverride) {
        var status = string(row, "status");
        var start = startOverride != null ? startOverride : first(timestamp(row,"actualStart"), timestamp(row,"plannedDispatchAt"));
        var end = "CLOSED".equals(status) ? timestamp(row,"actualEnd") : null;
        if (end == null || start == null || !end.isAfter(start)) {
            LocalDateTime routeEnd = start != null && row.get("durationMinutes") instanceof Number minutes
                ? start.plusMinutes(minutes.longValue()) : null;
            var estimate = etaOverride == null ? timestamp(row,"latestEta") : etaOverride;
            end = latest(latest(routeEnd, estimate), timestamp(row,"lastAppointment"));
            if (start != null && (end == null || !end.isAfter(start))) end = start.plusMinutes(DEFAULT_MINUTES);
        }
        // A vehicle still on an active trip remains occupied even when the previous ETA has passed.
        if ((startOverride != null || ACTIVE.contains(status)) && (end == null || !end.isAfter(now))) {
            end = now.plusMinutes(DEFAULT_MINUTES);
        }
        return new Booking(uuid(row,"id"),string(row,"reference"),status,uuid(row,"vehicleId"),uuid(row,"trailerId"),
            uuid(row,"driverId"),uuid(row,"helperId"),uuid(row,"containerId"),start,end);
    }

    void requireNoOverlap(TransportScope scope, Booking requested) {
        if (requested.startsAt() == null || !requested.hasResources()) return;
        var existing = reservations(scope);
        requireFree(existing, requested, requested.vehicleId(), "VEHICLE", "Vehicle");
        requireFree(existing, requested, requested.trailerId(), "TRAILER", "Trailer");
        requireFree(existing, requested, requested.driverId(), "DRIVER", "Driver");
        requireFree(existing, requested, requested.helperId(), "HELPER", "Co-driver");
        requireFree(existing, requested, requested.containerId(), "CONTAINER", "Container");
    }

    boolean conflicts(TransportScope scope, Booking requested) {
        if (!requested.hasResources()) return false;
        return reservations(scope).stream().filter(booking -> !Objects.equals(booking.tripId(), requested.tripId()))
            .anyMatch(booking -> booking.overlaps(requested.startsAt(), requested.endsAt()) &&
                (booking.owns(requested.vehicleId()) || booking.owns(requested.trailerId()) ||
                    booking.owns(requested.driverId()) || booking.owns(requested.helperId()) || booking.owns(requested.containerId())));
    }

    private static void requireFree(List<Booking> existing, Booking requested, UUID resource, String kind, String label) {
        if (resource == null) return;
        existing.stream().filter(booking -> !Objects.equals(booking.tripId(), requested.tripId()))
            .filter(booking -> booking.overlaps(resource, requested.startsAt(), requested.endsAt()))
            .findFirst().ifPresent(booking -> {
                var error = new ResponseStatusException(HttpStatus.CONFLICT,
                    label + " is booked on overlapping trip " + booking.reference());
                var problem = error.getBody();
                problem.setProperty("code","RESOURCE_DOUBLE_BOOKED");
                problem.setProperty("resourceKind",kind);
                problem.setProperty("tripReference",booking.reference());
                problem.setProperty("startsAt",requested.startsAt().toString());
                problem.setProperty("endsAt",requested.endsAt().toString());
                if (booking.startsAt() != null) problem.setProperty("conflictStartsAt",booking.startsAt().toString());
                if (booking.endsAt() != null) problem.setProperty("conflictEndsAt",booking.endsAt().toString());
                throw error;
            });
    }

    private static LocalDateTime first(LocalDateTime preferred, LocalDateTime fallback) {
        return preferred == null ? fallback : preferred;
    }

    private static LocalDateTime latest(LocalDateTime one, LocalDateTime other) {
        if (one == null) return other;
        return other == null || one.isAfter(other) ? one : other;
    }

    private static LocalDateTime earlier(LocalDateTime one, LocalDateTime other) {
        return one.isBefore(other) ? one : other;
    }

    private record AssignmentChange(UUID vehicleId, UUID driverId, LocalDateTime at) { }

    public record Booking(UUID tripId, String reference, String status, UUID vehicleId, UUID trailerId, UUID driverId,
                          UUID helperId, UUID containerId, LocalDateTime startsAt, LocalDateTime endsAt) {
        private Booking segment(UUID vehicle, UUID driver, LocalDateTime start, LocalDateTime end) {
            return new Booking(tripId, reference, status, vehicle, trailerId, driver, helperId, containerId, start, end);
        }

        boolean hasResources() {
            return vehicleId != null || trailerId != null || driverId != null || helperId != null || containerId != null;
        }

        private boolean owns(UUID resource) {
            return resource != null && (resource.equals(vehicleId) || resource.equals(trailerId)
                || resource.equals(driverId) || resource.equals(helperId) || resource.equals(containerId));
        }

        public boolean overlaps(LocalDateTime from, LocalDateTime until) {
            return (startsAt == null || until == null || startsAt.isBefore(until))
                && (endsAt == null || from == null || endsAt.isAfter(from));
        }

        public boolean overlaps(UUID resource, LocalDateTime from, LocalDateTime until) {
            return owns(resource) && overlaps(from, until);
        }
    }
}
