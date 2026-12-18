package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.FuelDepotService.*;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/fleet-care/fuel/depot")
class FuelDepotController {
    private final TenantAccess access;
    private final FleetOperatingData operating;
    private final FuelDepotService depot;

    FuelDepotController(TenantAccess access, FleetOperatingData operating, FuelDepotService depot) {
        this.access = access;
        this.operating = operating;
        this.depot = depot;
    }

    @GetMapping
    Workspace workspace(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID tankId, @RequestParam(required = false) FuelDepotData.Kind eventType,
            @RequestParam(defaultValue = "25") int limit, @RequestParam(defaultValue = "0") int offset) {
        return depot.workspace(scope(user, tenantId, branchId, "view"), from, to, tankId, eventType, limit, offset);
    }

    @PostMapping("/tanks")
    @ResponseStatus(HttpStatus.CREATED)
    FuelDepotData.Tank tank(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @Valid @RequestBody NewTank request) {
        return depot.addTank(scope(user, tenantId, branchId, "create"), request);
    }

    @PutMapping("/tanks/{id}")
    FuelDepotData.Tank editTank(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @PathVariable UUID id, @Valid @RequestBody TankEdit request) {
        return depot.editTank(scope(user, tenantId, branchId, "update"), id, request);
    }

    @PostMapping("/pumps")
    @ResponseStatus(HttpStatus.CREATED)
    FuelDepotData.Pump pump(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @Valid @RequestBody NewPump request) {
        return depot.addPump(scope(user, tenantId, branchId, "create"), request);
    }

    @PutMapping("/pumps/{id}")
    FuelDepotData.Pump editPump(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @PathVariable UUID id, @Valid @RequestBody PumpEdit request) {
        return depot.editPump(scope(user, tenantId, branchId, "update"), id, request);
    }

    @PostMapping("/events")
    @ResponseStatus(HttpStatus.CREATED)
    FuelDepotData.Activity post(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @Valid @RequestBody PostEvent request) {
        String permission = switch (request.eventType()) {
            case RECEIPT, ISSUE -> "create";
            case STOCK_RECONCILIATION, METER_RECONCILIATION -> "update";
        };
        return depot.post(scope(user, tenantId, branchId, permission), request);
    }

    private FleetOperatingData.Scope scope(CurrentUser user, UUID tenant, UUID branch, String permission) {
        access.requireBranchPermission(user, tenant, branch, "fleet_care." + permission);
        return operating.scope(tenant, branch, user.id());
    }
}
