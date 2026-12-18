package com.tmsone.platform.fleet;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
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
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/fleet/driver-calendar")
class DriverAvailabilityController {
    private final TenantAccess access;
    private final DriverAvailabilityCalendar calendar;

    DriverAvailabilityController(TenantAccess access, DriverAvailabilityCalendar calendar) {
        this.access = access;
        this.calendar = calendar;
    }

    @GetMapping
    DriverAvailabilityCalendar.Calendar list(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        var scope = scope(user, tenantId, branchId, "fleet.view");
        boolean showAssignments = access.grantsFor(user, tenantId).permissionKeys().contains("transport.view");
        return calendar.calendar(scope, from, to, showAssignments);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    DriverAvailabilityCalendar.Period create(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody DriverAvailabilityCalendar.Input input) {
        return calendar.save(scope(user, tenantId, branchId, "fleet.update"), null, input);
    }

    @PutMapping("/{id}")
    DriverAvailabilityCalendar.Period update(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id, @Valid @RequestBody DriverAvailabilityCalendar.Input input) {
        return calendar.save(scope(user, tenantId, branchId, "fleet.update"), id, input);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @PathVariable UUID id, @RequestParam int version) {
        calendar.delete(scope(user, tenantId, branchId, "fleet.update"), id, version);
    }

    private FleetManagementScope scope(CurrentUser user, UUID tenantId, UUID branchId, String permission) {
        access.requireBranchPermission(user, tenantId, branchId, permission);
        return new FleetManagementScope(tenantId, branchId, user.id());
    }
}
