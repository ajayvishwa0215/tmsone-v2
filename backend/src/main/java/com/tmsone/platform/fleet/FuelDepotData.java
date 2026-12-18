package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.FleetOperatingData.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class FuelDepotData {
    private static final String TANK = """
        SELECT id,code,name,location,fuel_type,capacity_litres,stock_litres,average_unit_cost,active,version
        FROM fleet_fuel_tanks WHERE tenant_id=:tenant AND branch_id=:branch
        """;
    private static final String PUMP = """
        SELECT id,tank_id,code,name,meter_litres,active,version
        FROM fleet_fuel_pumps WHERE tenant_id=:tenant AND branch_id=:branch
        """;
    private static final String EVENT_FROM = """
        FROM fleet_fuel_depot_events e
        JOIN fleet_fuel_tanks t ON (t.tenant_id,t.branch_id,t.id)=(e.tenant_id,e.branch_id,e.tank_id)
        LEFT JOIN fleet_fuel_pumps p ON (p.tenant_id,p.branch_id,p.id)=(e.tenant_id,e.branch_id,e.pump_id)
        LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(e.tenant_id,e.branch_id,e.vehicle_id)
        LEFT JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id)=(e.tenant_id,e.branch_id,e.driver_id)
        LEFT JOIN transport_trips tr ON (tr.tenant_id,tr.branch_id,tr.id)=(e.tenant_id,e.branch_id,e.trip_id)
        JOIN app_users u ON u.id=e.actor_id
        WHERE e.tenant_id=:tenant AND e.branch_id=:branch
        """;
    private static final String EVENT_SELECT = """
        SELECT e.id,e.tank_id,t.code AS tank_code,t.fuel_type,e.pump_id,p.code AS pump_code,e.event_type,e.occurred_at,
            e.reference,e.quantity_delta,e.before_litres,e.after_litres,e.before_meter_litres,e.after_meter_litres,
            e.unit_price,e.value_amount,v.code AS vehicle_code,d.name AS driver_name,tr.reference AS trip_reference,
            e.fill_id,u.display_name AS actor_name,e.notes
        """ + EVENT_FROM;
    private static final String ACTIVITY_FILTER = """
        AND e.occurred_at >= :from AND e.occurred_at < :until
        AND (CAST(:tank AS uuid) IS NULL OR e.tank_id=:tank)
        AND (CAST(:kind AS text) IS NULL OR e.event_type=:kind)
        """;
    private static final RowMapper<Tank> TANK_ROW = (rs, row) -> new Tank(
        rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"), rs.getString("location"),
        rs.getString("fuel_type"), rs.getBigDecimal("capacity_litres"), rs.getBigDecimal("stock_litres"),
        rs.getBigDecimal("average_unit_cost"), rs.getBoolean("active"), rs.getLong("version"));
    private static final RowMapper<Pump> PUMP_ROW = (rs, row) -> new Pump(
        rs.getObject("id", UUID.class), rs.getObject("tank_id", UUID.class), rs.getString("code"), rs.getString("name"),
        rs.getBigDecimal("meter_litres"), rs.getBoolean("active"), rs.getLong("version"));
    private static final RowMapper<Activity> EVENT_ROW = (rs, row) -> new Activity(
        rs.getObject("id", UUID.class), rs.getObject("tank_id", UUID.class), rs.getString("tank_code"),
        rs.getString("fuel_type"), rs.getObject("pump_id", UUID.class), rs.getString("pump_code"),
        Kind.valueOf(rs.getString("event_type")), rs.getObject("occurred_at", OffsetDateTime.class), rs.getString("reference"),
        rs.getBigDecimal("quantity_delta"), rs.getBigDecimal("before_litres"), rs.getBigDecimal("after_litres"),
        rs.getBigDecimal("before_meter_litres"), rs.getBigDecimal("after_meter_litres"), rs.getBigDecimal("unit_price"),
        rs.getBigDecimal("value_amount"), rs.getString("vehicle_code"), rs.getString("driver_name"), rs.getString("trip_reference"),
        rs.getObject("fill_id", UUID.class), rs.getString("actor_name"), rs.getString("notes"));

    private final NamedParameterJdbcTemplate jdbc;

    FuelDepotData(JdbcTemplate template) {
        jdbc = new NamedParameterJdbcTemplate(template);
    }

    List<Tank> tanks(Scope scope) {
        return jdbc.query(TANK + " ORDER BY active DESC,code", params(scope), TANK_ROW);
    }

    List<Pump> pumps(Scope scope) {
        return jdbc.query(PUMP + " ORDER BY active DESC,code", params(scope), PUMP_ROW);
    }

    Tank tank(Scope scope, UUID id) {
        return jdbc.query(TANK + " AND id=:id", params(scope).addValue("id", id), TANK_ROW)
            .stream().findFirst().orElseThrow(() -> missing("Fuel tank was not found in this branch"));
    }

    Pump pump(Scope scope, UUID id) {
        return jdbc.query(PUMP + " AND id=:id", params(scope).addValue("id", id), PUMP_ROW)
            .stream().findFirst().orElseThrow(() -> missing("Fuel pump was not found in this branch"));
    }

    UUID insertTank(Scope scope, String code, String name, String location, String fuel, BigDecimal capacity) {
        return jdbc.queryForObject("""
            INSERT INTO fleet_fuel_tanks(tenant_id,branch_id,code,name,location,fuel_type,capacity_litres)
            VALUES (:tenant,:branch,:code,:name,:location,:fuel,:capacity) RETURNING id
            """, params(scope).addValue("code", code).addValue("name", name).addValue("location", location)
                .addValue("fuel", fuel).addValue("capacity", capacity), UUID.class);
    }

    void editTank(Scope scope, UUID id, String name, String location, BigDecimal capacity, boolean active) {
        jdbc.update("""
            UPDATE fleet_fuel_tanks SET name=:name,location=:location,capacity_litres=:capacity,active=:active,version=version+1
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, params(scope).addValue("id", id).addValue("name", name).addValue("location", location)
                .addValue("capacity", capacity).addValue("active", active));
    }

    UUID insertPump(Scope scope, UUID tank, String code, String name, BigDecimal meter) {
        return jdbc.queryForObject("""
            INSERT INTO fleet_fuel_pumps(tenant_id,branch_id,tank_id,code,name,meter_litres)
            VALUES (:tenant,:branch,:tank,:code,:name,:meter) RETURNING id
            """, params(scope).addValue("tank", tank).addValue("code", code).addValue("name", name)
                .addValue("meter", meter), UUID.class);
    }

    void editPump(Scope scope, UUID id, String name, boolean active) {
        jdbc.update("""
            UPDATE fleet_fuel_pumps SET name=:name,active=:active,version=version+1
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, params(scope).addValue("id", id).addValue("name", name).addValue("active", active));
    }

    boolean hasActivePumps(Scope scope, UUID tank) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM fleet_fuel_pumps WHERE tenant_id=:tenant AND branch_id=:branch AND tank_id=:tank AND active)
            """, params(scope).addValue("tank", tank), Boolean.class));
    }

    SavedRequest savedRequest(Scope scope, UUID request) {
        return jdbc.query("""
            SELECT id,fingerprint FROM fleet_fuel_depot_events
            WHERE tenant_id=:tenant AND branch_id=:branch AND request_id=:request
            """, params(scope).addValue("request", request), (rs, row) -> new SavedRequest(
                rs.getObject(1, UUID.class), rs.getString(2))).stream().findFirst().orElse(null);
    }

    OffsetDateTime latestEvent(Scope scope, UUID tank) {
        return jdbc.queryForObject("""
            SELECT max(occurred_at) FROM fleet_fuel_depot_events
            WHERE tenant_id=:tenant AND branch_id=:branch AND tank_id=:tank
            """, params(scope).addValue("tank", tank), OffsetDateTime.class);
    }

    Activity event(Scope scope, UUID id) {
        return jdbc.queryForObject(EVENT_SELECT + " AND e.id=:id", params(scope).addValue("id", id), EVENT_ROW);
    }

    Page events(Scope scope, LocalDate from, LocalDate to, UUID tank, Kind kind, int limit, int offset) {
        var p = params(scope).addValue("from", scope.dayStart(from)).addValue("until", scope.dayStart(to.plusDays(1)))
            .addValue("tank", tank).addValue("kind", kind == null ? null : kind.name()).addValue("limit", limit).addValue("offset", offset);
        return new Page(jdbc.query(EVENT_SELECT + ACTIVITY_FILTER
                + " ORDER BY e.occurred_at DESC,e.created_at DESC,e.id DESC LIMIT :limit OFFSET :offset", p, EVENT_ROW),
            jdbc.queryForObject("SELECT count(*) " + EVENT_FROM + ACTIVITY_FILTER, p, Long.class));
    }

    void updateStock(Scope scope, UUID tank, BigDecimal stock, BigDecimal average) {
        jdbc.update("""
            UPDATE fleet_fuel_tanks SET stock_litres=:stock,average_unit_cost=:average
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, params(scope).addValue("id", tank).addValue("stock", stock).addValue("average", average));
    }

    void updateMeter(Scope scope, UUID pump, BigDecimal meter) {
        jdbc.update("UPDATE fleet_fuel_pumps SET meter_litres=:meter WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id",
            params(scope).addValue("id", pump).addValue("meter", meter));
    }

    UUID insertEvent(Scope scope, Entry e) {
        var fill = e.fill();
        return jdbc.queryForObject("""
            INSERT INTO fleet_fuel_depot_events(tenant_id,branch_id,tank_id,pump_id,event_type,occurred_at,reference,request_id,
                fingerprint,quantity_delta,before_litres,after_litres,before_meter_litres,after_meter_litres,unit_price,value_amount,
                vehicle_id,driver_id,trip_id,fill_id,notes,actor_id)
            VALUES (:tenant,:branch,:tank,:pump,:kind,:at,:reference,:request,:fingerprint,:delta,:before,:after,:beforeMeter,:afterMeter,
                :price,:value,:vehicle,:driver,:trip,:fill,:notes,:actor) RETURNING id
            """, params(scope).addValue("tank", e.tank()).addValue("pump", e.pump()).addValue("kind", e.kind().name())
                .addValue("at", e.at()).addValue("reference", e.reference()).addValue("request", e.request())
                .addValue("fingerprint", e.fingerprint()).addValue("delta", e.after().subtract(e.before()))
                .addValue("before", e.before()).addValue("after", e.after()).addValue("beforeMeter", e.beforeMeter())
                .addValue("afterMeter", e.afterMeter()).addValue("price", e.price()).addValue("value", e.value())
                .addValue("vehicle", fill == null ? null : fill.vehicleId()).addValue("driver", fill == null ? null : fill.driverId())
                .addValue("trip", fill == null ? null : fill.tripId()).addValue("fill", fill == null ? null : fill.id())
                .addValue("notes", e.notes()).addValue("actor", scope.actor()), UUID.class);
    }

    private static MapSqlParameterSource params(Scope scope) {
        return new MapSqlParameterSource("tenant", scope.tenant()).addValue("branch", scope.branch());
    }

    enum Kind { RECEIPT, ISSUE, STOCK_RECONCILIATION, METER_RECONCILIATION }

    record Tank(UUID id, String code, String name, String location, String fuelType, BigDecimal capacityLitres,
                BigDecimal stockLitres, BigDecimal averageUnitCost, boolean active, long version) { }
    record Pump(UUID id, UUID tankId, String code, String name, BigDecimal meterLitres, boolean active, long version) { }
    record SavedRequest(UUID id, String fingerprint) { }
    record Activity(UUID id, UUID tankId, String tankCode, String fuelType, UUID pumpId, String pumpCode, Kind eventType,
                    OffsetDateTime occurredAt, String reference, BigDecimal quantityDelta, BigDecimal beforeLitres,
                    BigDecimal afterLitres, BigDecimal beforeMeterLitres, BigDecimal afterMeterLitres, BigDecimal unitPrice,
                    BigDecimal valueAmount, String vehicleCode, String driverName, String tripReference, UUID fillId,
                    String actorName, String notes) { }
    record Page(List<Activity> rows, long total) { }
    record Entry(UUID tank, UUID pump, Kind kind, OffsetDateTime at, String reference, UUID request, String fingerprint,
                 BigDecimal before, BigDecimal after, BigDecimal beforeMeter, BigDecimal afterMeter, BigDecimal price,
                 BigDecimal value, FleetFuelService.Fill fill, String notes) { }
}
