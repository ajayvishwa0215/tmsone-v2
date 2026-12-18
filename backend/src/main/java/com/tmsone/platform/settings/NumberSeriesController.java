package com.tmsone.platform.settings;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/number-series")
class NumberSeriesController {
    private final TenantAccess access;
    private final NumberSeries series;

    NumberSeriesController(TenantAccess access, NumberSeries series) {
        this.access = access;
        this.series = series;
    }

    @GetMapping
    Workspace workspace(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant) {
        access.requirePermission(user, tenant, "settings.view");
        var grants = access.grantsFor(user, tenant);
        boolean canManage = grants.canManageIam() && grants.permissionKeys().contains("settings.configure");
        return new Workspace(canManage, series.list(tenant));
    }

    @PutMapping("/{code}")
    NumberSeries.Series save(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant,
            @PathVariable String code, @Valid @RequestBody NumberSeries.Update input) {
        access.requirePermission(user, tenant, "settings.view");
        access.requirePermission(user, tenant, "settings.configure");
        access.requireIamManager(user, tenant);
        return series.save(tenant, user.id(), code, input);
    }

    record Workspace(boolean canManage, List<NumberSeries.Series> series) { }
}
