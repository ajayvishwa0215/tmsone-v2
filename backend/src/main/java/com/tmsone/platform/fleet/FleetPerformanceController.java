package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.FleetPerformanceData.*;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/fleet/resources/{resourceId}/performance")
class FleetPerformanceController {
    private final JdbcTemplate jdbc;
    private final TenantAccess access;
    private final FleetOperatingData data;
    private final VehiclePerformanceMetrics vehicles;
    private final DriverPerformanceMetrics drivers;

    FleetPerformanceController(JdbcTemplate jdbc, TenantAccess access, FleetOperatingData data,
                               VehiclePerformanceMetrics vehicles, DriverPerformanceMetrics drivers) {
        this.jdbc = jdbc;
        this.access = access;
        this.data = data;
        this.vehicles = vehicles;
        this.drivers = drivers;
    }

    @GetMapping
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Report report(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                  @PathVariable UUID resourceId, @RequestParam(defaultValue = "WEEKLY") Cadence cadence,
                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate through) {
        access.requireBranchPermission(user, tenantId, branchId, "fleet.view");
        var permissions = access.grantsFor(user, tenantId).permissionKeys();
        var branch = data.scope(tenantId, branchId, user.id());
        var today = LocalDate.now(branch.zone());
        var end = through == null ? today : through;
        if (end.isAfter(today) || end.isBefore(LocalDate.of(1900, 1, 1))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a report end date up to today");
        }
        var subject = jdbc.query("""
            SELECT r.id,r.code,r.name,r.kind,v.code AS default_vehicle
            FROM transport_resources r
            LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(r.tenant_id,r.branch_id,r.default_vehicle_id)
                AND r.kind='DRIVER' AND v.kind='VEHICLE'
            WHERE r.tenant_id=? AND r.branch_id=? AND r.id=? AND r.kind IN ('VEHICLE','DRIVER')
            """, (rs, index) -> new Subject(rs.getObject("id", UUID.class), rs.getString("code"),
                rs.getString("name"), rs.getString("kind"), rs.getString("default_vehicle")), tenantId, branchId, resourceId)
            .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                "Vehicle or driver was not found in this branch"));

        boolean transport = permissions.contains("transport.view");
        var scope = new Scope(tenantId, branchId, resourceId, branch.zone(), transport,
            permissions.contains("fleet_care.view"), permissions.contains("digital.view"),
            transport && permissions.contains("control_tower.view"));
        var current = cadence.endingOn(end);
        var previous = cadence.endingOn(current.from().minusDays(1));
        boolean driver = "DRIVER".equals(subject.kind());
        return new Report(subject, branch.zone().getId(), branch.currency(), cadence, current, previous,
            driver ? drivers.collect(scope, current) : vehicles.collect(scope, current),
            driver ? drivers.collect(scope, previous) : vehicles.collect(scope, previous));
    }
}
