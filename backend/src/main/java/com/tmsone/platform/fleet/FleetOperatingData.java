package com.tmsone.platform.fleet;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
class FleetOperatingData {
    private static final RowMapper<Asset> ASSET = (rs, row) -> new Asset(rs.getObject("id", UUID.class),
        rs.getString("code"), rs.getString("name"), rs.getString("kind"), rs.getObject("odometer_km", Long.class),
        rs.getString("ownership"), rs.getObject("in_service_date", LocalDate.class), rs.getBigDecimal("acquisition_cost"));
    private static final RowMapper<Meter> METER = (rs, row) -> new Meter(rs.getObject("id", UUID.class),
        rs.getObject("measured_at", OffsetDateTime.class), rs.getLong("kilometres"),
        rs.getString("source"), rs.getString("reference"), rs.getString("notes"));
    private static final String METER_SCOPE = """
        SELECT id, measured_at, kilometres, source, reference, notes FROM fleet_odometer_readings
        WHERE tenant_id=? AND branch_id=? AND vehicle_id=?
        """;
    private final JdbcTemplate jdbc;

    FleetOperatingData(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Scope scope(UUID tenant, UUID branch, UUID actor) {
        return jdbc.queryForObject("""
            SELECT b.timezone, t.currency FROM branches b JOIN tenants t ON t.id=b.tenant_id
            WHERE b.tenant_id=? AND b.id=? AND b.active
            """, (rs, row) -> new Scope(tenant, branch, actor, ZoneId.of(rs.getString(1)), rs.getString(2)), tenant, branch);
    }

    void lockBranch(Scope scope) {
        jdbc.queryForObject("SELECT id FROM branches WHERE tenant_id=? AND id=? FOR UPDATE", UUID.class, scope.tenant(), scope.branch());
    }

    List<Asset> assets(Scope scope) {
        return jdbc.query("""
            SELECT id, code, name, kind, odometer_km, ownership, in_service_date, acquisition_cost
            FROM transport_resources WHERE tenant_id=? AND branch_id=? AND kind IN ('VEHICLE','TRAILER')
            ORDER BY kind DESC, code
            """, ASSET, scope.tenant(), scope.branch());
    }

    Asset asset(Scope scope, UUID vehicleId) {
        return jdbc.query("""
            SELECT id, code, name, kind, odometer_km, ownership, in_service_date, acquisition_cost
            FROM transport_resources WHERE tenant_id=? AND branch_id=? AND id=? AND kind IN ('VEHICLE','TRAILER')
            """, ASSET, scope.tenant(), scope.branch(), vehicleId).stream().findFirst()
            .orElseThrow(() -> missing("Vehicle or trailer was not found in this branch"));
    }

    List<Meter> readings(Scope scope, UUID vehicleId) {
        asset(scope, vehicleId);
        return jdbc.query(METER_SCOPE + " ORDER BY measured_at DESC", METER, scope.tenant(), scope.branch(), vehicleId);
    }

    Meter firstInWindow(Scope scope, UUID vehicleId, OffsetDateTime start, OffsetDateTime end) {
        return jdbc.query(METER_SCOPE + " AND measured_at >= ? AND measured_at < ? ORDER BY measured_at LIMIT 1",
            METER, scope.tenant(), scope.branch(), vehicleId, start, end).stream().findFirst().orElse(null);
    }

    Meter lastBefore(Scope scope, UUID vehicleId, OffsetDateTime limit, boolean inclusive) {
        String comparison = inclusive ? " AND measured_at <= ?" : " AND measured_at < ?";
        return jdbc.query(METER_SCOPE + comparison + " ORDER BY measured_at DESC LIMIT 1", METER,
            scope.tenant(), scope.branch(), vehicleId, limit).stream().findFirst().orElse(null);
    }

    Meter firstAfter(Scope scope, UUID vehicleId, OffsetDateTime instant) {
        return jdbc.query(METER_SCOPE + " AND measured_at > ? ORDER BY measured_at LIMIT 1", METER,
            scope.tenant(), scope.branch(), vehicleId, instant).stream().findFirst().orElse(null);
    }

    Meter recordMeter(Scope scope, UUID vehicleId, OffsetDateTime measuredAt, long kilometres, String source,
            String reference, String notes, Long previousKm) {
        asset(scope, vehicleId);
        Meter prior = lastBefore(scope, vehicleId, measuredAt, true);
        if (prior != null && prior.measuredAt().isEqual(measuredAt)) {
            if (prior.kilometres() == kilometres) return prior;
            throw conflict("Another reading exists at the same time with a different odometer");
        }
        if (previousKm != null && (prior == null || prior.kilometres() != previousKm)) {
            throw conflict("The previous reading does not match the odometer history for this date");
        }
        Meter next = firstAfter(scope, vehicleId, measuredAt);
        if (prior != null && prior.kilometres() > kilometres || next != null && next.kilometres() < kilometres) {
            throw conflict("Odometer reading conflicts with the earlier or later readings for this asset");
        }
        Meter newMeter = jdbc.queryForObject("""
            INSERT INTO fleet_odometer_readings(tenant_id,branch_id,vehicle_id,measured_at,kilometres,source,reference,notes)
            VALUES (?,?,?,?,?,?,?,?) RETURNING id,measured_at,kilometres,source,reference,notes
            """, METER, scope.tenant(), scope.branch(), vehicleId, measuredAt, kilometres, source, clean(reference), clean(notes));
        if (next == null) {
            jdbc.update("UPDATE transport_resources SET odometer_km=? WHERE tenant_id=? AND branch_id=? AND id=?",
                kilometres, scope.tenant(), scope.branch(), vehicleId);
        }
        return newMeter;
    }

    void audit(Scope scope, String event, String entity, UUID id) {
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (?,?,?,?,?,jsonb_build_object('branchId',CAST(? AS text)))
            """, scope.tenant(), scope.actor(), event, entity, id.toString(), scope.branch().toString());
    }

    static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    static ResponseStatusException invalid(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT, message); }
    static ResponseStatusException missing(String message) { return new ResponseStatusException(HttpStatus.NOT_FOUND, message); }

    record Scope(UUID tenant, UUID branch, UUID actor, ZoneId zone, String currency) {
        OffsetDateTime timestamp(LocalDateTime value) { return value.atZone(zone).toOffsetDateTime(); }
        OffsetDateTime dayStart(LocalDate value) { return value.atStartOfDay(zone).toOffsetDateTime(); }
    }

    record Asset(UUID id, String code, String name, String kind, Long odometerKm,
                 String ownership, LocalDate inServiceDate, BigDecimal acquisitionCost) { }

    record Meter(UUID id, OffsetDateTime measuredAt, long kilometres, String source, String reference, String notes) { }
}
