package com.tmsone.platform.fleet;

import com.tmsone.platform.transport.TransportBookings;
import com.tmsone.platform.transport.TransportBookings.Booking;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DriverAvailabilityCalendar {
    private static final String DETAILS = "id,driver_id,kind,starts_at,ends_at,notes,version";
    private static final String PERIODS = "SELECT " + DETAILS + " FROM fleet_driver_calendar_periods"
        + " WHERE tenant_id=:tenant AND branch_id=:branch AND active";
    private static final String BLOCKED_DETAIL = "The driver is unavailable for part of the scheduled trip. Check the driver calendar and shift.";
    private final NamedParameterJdbcTemplate jdbc;
    private final FleetManagementResources resources;
    private final TransportBookings bookings;

    DriverAvailabilityCalendar(JdbcTemplate jdbc, FleetManagementResources resources, TransportBookings bookings) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
        this.resources = resources;
        this.bookings = bookings;
    }

    @Transactional(readOnly = true)
    public Calendar calendar(FleetManagementScope scope, LocalDate from, LocalDate to, boolean showAssignments) {
        if (from.getYear()<1900 || to.getYear()>9998 || to.isBefore(from) || to.isAfter(from.plusDays(61))) {
            throw problem(HttpStatus.BAD_REQUEST, "CALENDAR_DATE_RANGE", "Choose a date range of up to 62 days.");
        }
        var start = from.atStartOfDay();
        var end = to.plusDays(1).atStartOfDay();
        var drivers = resources.list(scope, "DRIVER").stream().map(row -> new Driver((UUID) row.get("id"),
            (String) row.get("code"), (String) row.get("name"), (String) row.get("shiftStart"),
            (String) row.get("shiftEnd"), (String) row.get("availability"))).toList();
        var assignments = showAssignments
            ? bookings.assignments(scope.tenantId(), scope.branchId(), start, end).stream().flatMap(DriverAvailabilityCalendar::assignments).toList()
            : List.<Assignment>of();
        return new Calendar(resources.zone(scope).getId(), from, to, drivers, periods(scope.parameters(), start, end), assignments);
    }

    @Transactional
    public Period save(FleetManagementScope scope, UUID id, Input input) {
        resources.lockBranch(scope);
        var old = id==null ? null : requiredPeriod(scope, id, input.version());
        var now = LocalDateTime.now(resources.zone(scope));
        var proposed = new Period(id, input.driverId(), input.kind(), input.start(), input.end(),
            FleetManagementResources.clean(input.notes()), old==null ? 1 : old.version()+1);
        if (proposed.start().getYear()<1900 || proposed.end().getYear()>9998 || !proposed.end().isAfter(proposed.start())
                || !proposed.end().isAfter(now) || proposed.end().isAfter(proposed.start().plusDays(366))) {
            throw problem(HttpStatus.BAD_REQUEST, "CALENDAR_DATE_RANGE",
                "Choose an end after the start and in the future. A period can span up to 366 days.");
        }
        var shift = requiredShift(scope.tenantId(), scope.branchId(), proposed.driverId());
        var existing = driverPeriods(scope.parameters(), proposed.driverId(), proposed.start(), proposed.end());
        if (existing.stream().anyMatch(period -> !period.id().equals(id))) {
            throw problem(HttpStatus.CONFLICT, "CALENDAR_PERIOD_OVERLAP", "An availability period already overlaps those dates for this driver.");
        }
        ensureAssignmentSafety(scope, old, proposed, shift);
        var params = scope.parameters().addValue("id", id).addValue("driver", proposed.driverId()).addValue("kind", proposed.kind().name())
            .addValue("start", proposed.start()).addValue("end", proposed.end()).addValue("notes", proposed.notes());
        String write = old==null ? """
            INSERT INTO fleet_driver_calendar_periods(tenant_id,branch_id,driver_id,kind,starts_at,ends_at,notes)
            VALUES (:tenant,:branch,:driver,:kind,:start,:end,:notes)
            """ : """
            UPDATE fleet_driver_calendar_periods SET driver_id=:driver,kind=:kind,starts_at=:start,ends_at=:end,
                notes=:notes,version=version+1 WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id AND active
            """;
        var saved = jdbc.queryForObject(write + " RETURNING " + DETAILS, params, DriverAvailabilityCalendar::period);
        resources.audit(scope, old==null ? "fleet.driver_calendar.created" : "fleet.driver_calendar.updated", "resource", saved.driverId());
        return saved;
    }

    @Transactional
    public void delete(FleetManagementScope scope, UUID id, int version) {
        resources.lockBranch(scope);
        var old = requiredPeriod(scope, id, version);
        ensureAssignmentSafety(scope, old, null, null);
        jdbc.update("""
            UPDATE fleet_driver_calendar_periods SET active=false,version=version+1
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id AND active
            """, scope.parameters().addValue("id", id));
        resources.audit(scope, "fleet.driver_calendar.removed", "resource", old.driverId());
    }

    public Map<UUID,List<Period>> periodsForScheduling(UUID tenant, UUID branch, LocalDateTime start, LocalDateTime end) {
        return periods(scope(tenant, branch), start, end).stream().collect(Collectors.groupingBy(Period::driverId));
    }

    public void requireAvailable(UUID tenant, UUID branch, UUID driverId, LocalDateTime start, LocalDateTime end) {
        if (!available(tenant, branch, driverId, start, end)) {
            throw problem(HttpStatus.CONFLICT, "DRIVER_CALENDAR_UNAVAILABLE", BLOCKED_DETAIL);
        }
    }

    public boolean available(UUID tenant, UUID branch, UUID driverId, LocalDateTime start, LocalDateTime end) {
        if (driverId==null || start==null || end==null || !end.isAfter(start)) return true;
        var shift = requiredShift(tenant, branch, driverId);
        return available(driverPeriods(scope(tenant, branch), driverId, start, end), shift.start(), shift.end(), start, end);
    }

    public static boolean available(List<Period> periods, LocalTime shiftStart, LocalTime shiftEnd,
                                    LocalDateTime start, LocalDateTime end) {
        if (periods.stream().anyMatch(period -> period.kind()!=Kind.AVAILABLE
                && period.start().isBefore(end) && period.end().isAfter(start))) return false;
        if (shiftStart==null || shiftEnd==null || shiftStart.equals(shiftEnd)) return true;

        // Normal shift and adjacent extensions together must cover the entire trip.
        var cursor = start;
        while (cursor.isBefore(end)) {
            var coveredUntil = recurringShiftEnd(cursor, shiftStart, shiftEnd);
            for (var period : periods) {
                if (period.kind()==Kind.AVAILABLE && !period.start().isAfter(cursor) && period.end().isAfter(coveredUntil)) {
                    coveredUntil = period.end();
                }
            }
            if (!coveredUntil.isAfter(cursor)) return false;
            cursor = coveredUntil;
        }
        return true;
    }

    private static LocalDateTime recurringShiftEnd(LocalDateTime time, LocalTime start, LocalTime end) {
        var day = time.toLocalDate();
        boolean overnight = end.isBefore(start);
        if (overnight && time.toLocalTime().isBefore(end)) day = day.minusDays(1);
        var shiftEnd = (overnight ? day.plusDays(1) : day).atTime(end);
        return !time.isBefore(day.atTime(start)) && time.isBefore(shiftEnd) ? shiftEnd : time;
    }

    private void ensureAssignmentSafety(FleetManagementScope scope, Period old, Period proposed, Shift shift) {
        if ((old==null || old.kind()!=Kind.AVAILABLE) && (proposed==null || proposed.kind()==Kind.AVAILABLE)) return;
        for (var booking : bookings.reservations(scope.tenantId(), scope.branchId())) {
            if (proposed!=null && proposed.kind()!=Kind.AVAILABLE
                    && booking.overlaps(proposed.driverId(), proposed.start(), proposed.end())) throw assignmentConflict();
            if (old==null || old.kind()!=Kind.AVAILABLE || !booking.overlaps(old.driverId(), old.start(), old.end())
                    || booking.startsAt()==null || booking.endsAt()==null) continue;
            var before = driverPeriods(scope.parameters(), old.driverId(), booking.startsAt(), booking.endsAt());
            var after = new ArrayList<>(before.stream().filter(period -> !period.id().equals(old.id())).toList());
            boolean sameDriver = proposed!=null && proposed.driverId().equals(old.driverId());
            if (sameDriver) after.add(proposed);
            var previousShift = sameDriver ? shift : requiredShift(scope.tenantId(), scope.branchId(), old.driverId());
            if (available(before, previousShift.start(), previousShift.end(), booking.startsAt(), booking.endsAt())
                    && !available(after, previousShift.start(), previousShift.end(), booking.startsAt(), booking.endsAt())) {
                throw assignmentConflict();
            }
        }
    }

    private Period requiredPeriod(FleetManagementScope scope, UUID id, Integer version) {
        var rows = jdbc.query(PERIODS + " AND id=:id", scope.parameters().addValue("id", id), DriverAvailabilityCalendar::period);
        if (rows.isEmpty()) throw problem(HttpStatus.NOT_FOUND, "CALENDAR_NOT_FOUND", "The availability period was not found in this branch.");
        var period = rows.getFirst();
        if (version==null || version!=period.version()) {
            throw problem(HttpStatus.CONFLICT, "CALENDAR_VERSION", "The availability period changed. Refresh the calendar and try again.");
        }
        if (!period.end().isAfter(LocalDateTime.now(resources.zone(scope)))) {
            throw problem(HttpStatus.CONFLICT, "CALENDAR_DATE_RANGE", "An elapsed availability period cannot be changed.");
        }
        return period;
    }

    private Shift requiredShift(UUID tenant, UUID branch, UUID driver) {
        var shifts = jdbc.query("""
            SELECT shift_start,shift_end FROM transport_resources
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:driver AND kind='DRIVER'
            """, scope(tenant, branch).addValue("driver", driver),
            (rs, row) -> new Shift(rs.getObject(1, LocalTime.class), rs.getObject(2, LocalTime.class)));
        if (shifts.isEmpty()) throw problem(HttpStatus.BAD_REQUEST, "CALENDAR_DRIVER_INVALID", "Choose an existing driver in this branch.");
        return shifts.getFirst();
    }

    private List<Period> periods(MapSqlParameterSource scope, LocalDateTime start, LocalDateTime end) {
        return queryPeriods("", scope, start, end);
    }

    private List<Period> driverPeriods(MapSqlParameterSource scope, UUID driverId, LocalDateTime start, LocalDateTime end) {
        return queryPeriods(" AND driver_id=:driver", scope.addValue("driver", driverId), start, end);
    }

    private List<Period> queryPeriods(String predicate, MapSqlParameterSource scope, LocalDateTime start, LocalDateTime end) {
        return jdbc.query(PERIODS + predicate + " AND starts_at < :end AND ends_at > :start ORDER BY starts_at, ends_at, id",
            scope.addValue("start", start).addValue("end", end), DriverAvailabilityCalendar::period);
    }

    private static MapSqlParameterSource scope(UUID tenant, UUID branch) {
        return new MapSqlParameterSource().addValue("tenant", tenant).addValue("branch", branch);
    }

    private static Period period(ResultSet rs, int index) throws SQLException {
        return new Period(rs.getObject("id", UUID.class), rs.getObject("driver_id", UUID.class), Kind.valueOf(rs.getString("kind")),
            rs.getObject("starts_at", LocalDateTime.class), rs.getObject("ends_at", LocalDateTime.class), rs.getString("notes"), rs.getInt("version"));
    }

    private static Stream<Assignment> assignments(Booking booking) {
        return Stream.of(assignment(booking, booking.driverId(), "PRIMARY"), assignment(booking, booking.helperId(), "HELPER"))
            .filter(java.util.Objects::nonNull);
    }

    private static Assignment assignment(Booking booking, UUID driverId, String role) {
        return driverId==null || booking.startsAt()==null || booking.endsAt()==null ? null
            : new Assignment(booking.tripId(), booking.reference(), driverId, role, booking.startsAt(), booking.endsAt(), booking.status());
    }

    private static ResponseStatusException assignmentConflict() {
        return problem(HttpStatus.CONFLICT, "CALENDAR_ASSIGNMENT_CONFLICT", "The availability change conflicts with a scheduled trip. Reassign or reschedule the trip first.");
    }

    private static ResponseStatusException problem(HttpStatus status, String code, String detail) {
        var error = new ResponseStatusException(status, detail);
        error.getBody().setProperty("code", code);
        return error;
    }

    public enum Kind { AVAILABLE, UNAVAILABLE, LEAVE }

    public record Input(@NotNull UUID driverId, @NotNull Kind kind, @NotNull LocalDateTime start, @NotNull LocalDateTime end,
                        @Size(max=2000) String notes, @Positive Integer version) { }
    public record Period(UUID id, UUID driverId, Kind kind, LocalDateTime start, LocalDateTime end, String notes, int version) { }
    public record Driver(UUID id, String code, String name, String shiftStart, String shiftEnd, String availability) { }
    public record Assignment(UUID tripId, String reference, UUID driverId, String role, LocalDateTime start, LocalDateTime end, String status) { }
    public record Calendar(String timeZone, LocalDate from, LocalDate to, List<Driver> drivers, List<Period> periods,
                           List<Assignment> assignments) { }

    private record Shift(LocalTime start, LocalTime end) { }
}
