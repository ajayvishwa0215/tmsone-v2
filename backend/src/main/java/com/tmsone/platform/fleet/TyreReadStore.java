package com.tmsone.platform.fleet;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
public class TyreReadStore {
    private static final String SUMMARY = """
        SELECT t.id, t.serial, t.brand_model, t.tyre_size, t.purchased_on, t.purchase_cost, t.initial_tread_mm,
            t.last_tread_mm, t.last_condition, t.supplier, t.store_location, t.status,
            current_fit.id AS current_fitment_id, current_fit.vehicle_id, vehicle.code AS vehicle_code, vehicle.name AS vehicle_name,
            current_fit.position, current_fit.mounted_on, current_fit.mounted_odometer_km, current_fit.observed_odometer_km,
            inspection.next_inspection_on, open_retread.id AS pending_retread_id, COALESCE(mileage.km,0) mileage_km,
            COALESCE(retreads.count,0) retread_count, COALESCE(retreads.actual,0) retread_actual_cost
        FROM fleet_tyres t
        LEFT JOIN fleet_tyre_fitments current_fit ON (current_fit.tenant_id,current_fit.branch_id,current_fit.tyre_id)
            = (t.tenant_id,t.branch_id,t.id) AND current_fit.removed_on IS NULL
        LEFT JOIN transport_resources vehicle ON (vehicle.tenant_id,vehicle.branch_id,vehicle.id)
            = (current_fit.tenant_id,current_fit.branch_id,current_fit.vehicle_id)
        LEFT JOIN fleet_tyre_retreads open_retread ON (open_retread.tenant_id,open_retread.branch_id,open_retread.tyre_id)
            = (t.tenant_id,t.branch_id,t.id) AND open_retread.returned_on IS NULL
        LEFT JOIN LATERAL (
            SELECT i.next_inspection_on FROM fleet_tyre_inspections i
            WHERE (i.tenant_id,i.branch_id,i.tyre_id)=(t.tenant_id,t.branch_id,t.id)
              AND (current_fit.id IS NULL OR i.fitment_id=current_fit.id OR
                  (i.fitment_id IS NULL AND i.inspected_on>=current_fit.mounted_on))
            ORDER BY i.inspected_on DESC,i.created_at DESC,i.id DESC LIMIT 1
        ) inspection ON TRUE
        LEFT JOIN LATERAL (
            SELECT SUM(f.km) km FROM fleet_tyre_fitment_mileage f
            WHERE (f.tenant_id,f.branch_id,f.tyre_id)=(t.tenant_id,t.branch_id,t.id)
        ) mileage ON TRUE
        LEFT JOIN LATERAL (
            SELECT count(*) count, SUM(rr.actual_cost) actual FROM fleet_tyre_retreads rr
            WHERE (rr.tenant_id,rr.branch_id,rr.tyre_id)=(t.tenant_id,t.branch_id,t.id) AND rr.returned_on IS NOT NULL
        ) retreads ON TRUE
        WHERE t.tenant_id=? AND t.branch_id=?
        """;

    private static final String VEHICLES = """
        SELECT r.id,r.code,r.name,r.kind,r.tyre_count,r.road_axles,
           COALESCE(greatest(r.odometer_km,reading.last_known_km),0) AS odometer_km,
           (r.availability='BUSY' OR EXISTS (
               SELECT 1 FROM transport_trips t
               WHERE (t.tenant_id,t.branch_id)=(r.tenant_id,r.branch_id)
                 AND (t.vehicle_id=r.id OR t.trailer_id=r.id) AND t.status IN ('DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED')
           )) AS on_trip
        FROM transport_resources r
        LEFT JOIN LATERAL (
            SELECT max(COALESCE(f.removed_odometer_km,f.observed_odometer_km)) last_known_km
            FROM fleet_tyre_fitments f WHERE (f.tenant_id,f.branch_id,f.vehicle_id)=(r.tenant_id,r.branch_id,r.id)
        ) reading ON TRUE
        WHERE r.tenant_id=? AND r.branch_id=? AND r.kind IN ('VEHICLE','TRAILER')
        """;

    private static final RowMapper<Vehicle> VEHICLE_ROW = (rs, row) -> {
        String kind = rs.getString("kind");
        Integer tyreCount = rs.getObject("tyre_count", Integer.class);
        Integer axles = rs.getObject("road_axles", Integer.class);
        return new Vehicle(id(rs, "id"), rs.getString("code"), rs.getString("name"), kind, rs.getLong("odometer_km"),
            rs.getBoolean("on_trip"), tyreCount, TyreLayout.positions(kind, tyreCount, axles));
    };

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    public TyreReadStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
    }

    Set<String> registeredSerials(TyreScope scope, Set<String> serials) {
        if (serials.isEmpty()) return Set.of();
        return Set.copyOf(named.queryForList("""
            SELECT serial FROM fleet_tyres WHERE tenant_id=:tenant AND branch_id=:branch AND serial IN (:serials)
            """, Map.of("tenant", scope.tenantId(), "branch", scope.branchId(), "serials", serials), String.class));
    }

    Workspace workspace(TyreScope scope) {
        BranchInfo branch = branch(scope);
        var tyres = jdbc.query(SUMMARY + " ORDER BY t.serial", (rs, row) -> summary(rs, branch.asOf()), scope.tenantId(), scope.branchId());
        var vehicles = jdbc.query(VEHICLES + " ORDER BY r.code", VEHICLE_ROW, scope.tenantId(), scope.branchId());
        var locations = jdbc.queryForList("""
            SELECT DISTINCT store_location FROM fleet_tyres
            WHERE tenant_id=? AND branch_id=? AND store_location IS NOT NULL ORDER BY store_location
            """, String.class, scope.tenantId(), scope.branchId());
        int fitted = 0;
        int due = 0;
        int retreaded = 0;
        long measuredKm = 0;
        var measuredCost = BigDecimal.ZERO;
        for (Tyre tyre : tyres) {
            if ("FITTED".equals(tyre.status())) {
                fitted++;
                if (tyre.inspectionDue()) due++;
                if (tyre.retreadCount() > 0) retreaded++;
            }
            if (tyre.mileageKm() > 0 && tyre.totalCost() != null) {
                measuredKm += tyre.mileageKm();
                measuredCost = measuredCost.add(tyre.totalCost());
            }
        }
        return new Workspace(branch.currency(), branch.asOf(), tyres, vehicles, locations,
            TyreLayout.LEGACY_POSITIONS, new Metrics(fitted, due, retreaded, perKm(measuredCost, measuredKm)));
    }

    Detail detail(TyreScope scope, UUID tyreId) {
        var branch = branch(scope);
        Tyre tyre = jdbc.query(SUMMARY + " AND t.id=?", rs -> rs.next() ? summary(rs, branch.asOf()) : null,
            scope.tenantId(), scope.branchId(), tyreId);
        if (tyre == null) throw unknown("Tyre not found in this branch");
        var fitments = jdbc.query("""
            SELECT f.*,r.code vehicle_code,r.name vehicle_name,m.km
            FROM fleet_tyre_fitments f JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(f.tenant_id,f.branch_id,f.vehicle_id)
            JOIN fleet_tyre_fitment_mileage m ON (m.tenant_id,m.branch_id,m.id)=(f.tenant_id,f.branch_id,f.id)
            WHERE f.tenant_id=? AND f.branch_id=? AND f.tyre_id=?
            ORDER BY f.mounted_on DESC,(f.removed_on IS NULL) DESC,f.id
            """, (rs, row) -> new FitmentView(id(rs,"id"), id(rs,"vehicle_id"), rs.getString("vehicle_code"), rs.getString("vehicle_name"),
                rs.getString("position"), date(rs,"mounted_on"), rs.getLong("mounted_odometer_km"), rs.getLong("observed_odometer_km"),
                date(rs,"removed_on"), rs.getObject("removed_odometer_km",Long.class), rs.getLong("km")),
            scope.tenantId(),scope.branchId(),tyreId);
        var inspections = jdbc.query("""
            SELECT i.*,f.position,r.code vehicle_code
            FROM fleet_tyre_inspections i
            LEFT JOIN fleet_tyre_fitments f ON (f.tenant_id,f.branch_id,f.id)=(i.tenant_id,i.branch_id,i.fitment_id)
            LEFT JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(f.tenant_id,f.branch_id,f.vehicle_id)
            WHERE i.tenant_id=? AND i.branch_id=? AND i.tyre_id=?
            ORDER BY i.inspected_on DESC,i.created_at DESC,i.id DESC
            """, (rs, row) -> new Inspection(id(rs,"id"), date(rs,"inspected_on"), rs.getString("vehicle_code"), rs.getString("position"),
                rs.getBigDecimal("tread_mm"), rs.getBigDecimal("pressure_psi"), rs.getString("condition"), rs.getString("inspector"),
                rs.getObject("observed_odometer_km",Long.class), date(rs,"next_inspection_on"), rs.getString("notes")),
            scope.tenantId(),scope.branchId(),tyreId);
        var retreads = jdbc.query("""
            SELECT rr.*,r.code vehicle_code,f.position removed_position,f.removed_odometer_km
            FROM fleet_tyre_retreads rr
            LEFT JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(rr.tenant_id,rr.branch_id,rr.attributed_vehicle_id)
            LEFT JOIN fleet_tyre_fitments f ON (f.tenant_id,f.branch_id,f.id)=(rr.tenant_id,rr.branch_id,rr.removed_fitment_id)
            WHERE rr.tenant_id=? AND rr.branch_id=? AND rr.tyre_id=? ORDER BY rr.sent_on DESC,rr.id DESC
            """, (rs, row) -> new Retread(id(rs,"id"), date(rs,"sent_on"), date(rs,"expected_on"), rs.getString("supplier"),
                rs.getString("pattern"), rs.getString("vehicle_code"), rs.getString("removed_position"),
                rs.getObject("removed_odometer_km",Long.class), rs.getBigDecimal("tread_mm"), rs.getBigDecimal("quoted_cost"),
                date(rs,"returned_on"), rs.getBigDecimal("returned_tread_mm"), rs.getBigDecimal("actual_cost"),
                rs.getString("receipt_reference"), rs.getString("notes")), scope.tenantId(),scope.branchId(),tyreId);
        var events = jdbc.query("""
            SELECT e.*,COALESCE(u.display_name,'') actor,r.code vehicle_code FROM fleet_tyre_events e
            LEFT JOIN app_users u ON u.id=e.actor_id
            LEFT JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(e.tenant_id,e.branch_id,e.vehicle_id)
            WHERE e.tenant_id=? AND e.branch_id=? AND e.tyre_id=?
            ORDER BY e.event_on DESC,e.created_at DESC,e.id DESC
            """, (rs, row) -> new Event(id(rs,"id"), rs.getString("action"), date(rs,"event_on"),
                rs.getString("vehicle_code"), rs.getString("position"), rs.getString("reason"), rs.getString("notes"),
                rs.getString("actor"), rs.getObject("created_at",OffsetDateTime.class)), scope.tenantId(),scope.branchId(),tyreId);
        return new Detail(tyre,fitments,inspections,retreads,events);
    }

    BranchInfo branch(TyreScope scope) {
        return jdbc.queryForObject("""
            SELECT t.currency,(CURRENT_TIMESTAMP AT TIME ZONE b.timezone)::date AS as_of
            FROM branches b JOIN tenants t ON t.id=b.tenant_id WHERE b.tenant_id=? AND b.id=?
            """, (rs, row) -> new BranchInfo(rs.getString("currency").strip(), date(rs,"as_of")), scope.tenantId(),scope.branchId());
    }

    Vehicle vehicle(TyreScope scope, UUID id) {
        var result = jdbc.query(VEHICLES + " AND r.id=?", VEHICLE_ROW, scope.tenantId(),scope.branchId(),id);
        if (result.isEmpty()) throw unknown("Vehicle or trailer not found in this branch");
        return result.getFirst();
    }

    private static Tyre summary(ResultSet rs, LocalDate today) throws SQLException {
        String status = rs.getString("status");
        String condition = rs.getString("last_condition");
        LocalDate nextInspection = date(rs,"next_inspection_on");
        boolean due = "FITTED".equals(status) && (nextInspection == null || !nextInspection.isAfter(today)
            || "REPAIR".equals(condition) || "REMOVE_FROM_SERVICE".equals(condition));
        BigDecimal purchaseCost = rs.getBigDecimal("purchase_cost");
        BigDecimal retreadCost = rs.getBigDecimal("retread_actual_cost");
        BigDecimal total = purchaseCost == null ? null : purchaseCost.add(retreadCost);
        long mileage = rs.getLong("mileage_km");
        return new Tyre(id(rs,"id"),rs.getString("serial"),rs.getString("brand_model"),rs.getString("tyre_size"),
            date(rs,"purchased_on"),purchaseCost,rs.getBigDecimal("initial_tread_mm"),rs.getBigDecimal("last_tread_mm"),
            rs.getString("supplier"),rs.getString("store_location"),status,condition,id(rs,"current_fitment_id"),
            id(rs,"vehicle_id"),rs.getString("vehicle_code"),rs.getString("vehicle_name"),rs.getString("position"),date(rs,"mounted_on"),
            rs.getObject("mounted_odometer_km",Long.class),rs.getObject("observed_odometer_km",Long.class),nextInspection,due,id(rs,"pending_retread_id"),
            mileage, rs.getInt("retread_count"),retreadCost,total,perKm(total,mileage));
    }

    static ResponseStatusException unknown(String message) { return new ResponseStatusException(HttpStatus.NOT_FOUND, message); }
    static UUID id(ResultSet rs, String column) throws SQLException { return rs.getObject(column, UUID.class); }
    static LocalDate date(ResultSet rs, String column) throws SQLException { return rs.getObject(column, LocalDate.class); }
    private static BigDecimal perKm(BigDecimal spending, long km) {
        return spending == null || km <= 0 ? null : spending.divide(BigDecimal.valueOf(km),4,RoundingMode.HALF_UP);
    }

    record BranchInfo(String currency, LocalDate asOf) { }
    public record Vehicle(UUID id, String code, String name, String kind, long odometerKm, boolean onTrip,
                          Integer tyreCount, List<String> positions) { }
    public record Metrics(int fitted, int inspectionDue, int retreadsInService, BigDecimal costPerKm) { }
    public record Workspace(String currency, LocalDate asOf, List<Tyre> tyres, List<Vehicle> vehicles,
                            List<String> storeLocations, List<String> positions, Metrics metrics) { }
    public record Tyre(UUID id, String serial, String brandModel, String tyreSize, LocalDate purchasedOn, BigDecimal purchaseCost,
        BigDecimal initialTreadMm, BigDecimal treadMm, String supplier, String storeLocation, String status, String condition,
        UUID currentFitmentId, UUID vehicleId, String vehicleCode, String vehicleName, String position, LocalDate mountedOn,
        Long mountedOdometerKm, Long observedOdometerKm, LocalDate nextInspectionOn, boolean inspectionDue, UUID pendingRetreadId,
        long mileageKm, int retreadCount, BigDecimal retreadActualCost, BigDecimal totalCost, BigDecimal costPerKm) { }
    public record FitmentView(UUID id, UUID vehicleId, String vehicleCode, String vehicleName, String position, LocalDate mountedOn,
        long mountedOdometerKm, long observedOdometerKm, LocalDate removedOn, Long removedOdometerKm, long mileageKm) { }
    public record Inspection(UUID id, LocalDate inspectedOn, String vehicleCode, String position, BigDecimal treadMm,
        BigDecimal pressurePsi, String condition, String inspector, Long observedOdometerKm, LocalDate nextInspectionOn, String notes) { }
    public record Retread(UUID id, LocalDate sentOn, LocalDate expectedOn, String supplier, String pattern, String vehicleCode,
        String removedPosition, Long removedOdometerKm, BigDecimal treadMm, BigDecimal quotedCost, LocalDate returnedOn,
        BigDecimal returnedTreadMm, BigDecimal actualCost, String receiptReference, String notes) { }
    public record Event(UUID id, String action, LocalDate eventOn, String vehicleCode, String position, String reason, String notes,
        String actor, OffsetDateTime createdAt) { }
    public record Detail(Tyre tyre, List<FitmentView> fitments, List<Inspection> inspections, List<Retread> retreads, List<Event> events) { }
}
