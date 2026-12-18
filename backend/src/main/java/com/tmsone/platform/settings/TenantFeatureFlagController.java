package com.tmsone.platform.settings;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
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
@RequestMapping("/api/v1/tenants/{tenant}/branches/{branch}/settings/features")
class TenantFeatureFlagController {
    private final TenantAccess access;
    private final TenantFeatureFlags features;

    TenantFeatureFlagController(TenantAccess access, TenantFeatureFlags features) {
        this.access = access;
        this.features = features;
    }

    @GetMapping
    Workspace workspace(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch) {
        access.requireBranchAccess(user, tenant, branch);
        var grants = access.grantsFor(user, tenant);
        return new Workspace(features.list(tenant), grants.canManageIam() && grants.permissionKeys().contains("settings.configure"));
    }

    @PutMapping("/{key}")
    TenantFeatureFlags.Flag configure(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch,
            @PathVariable String key, @Valid @RequestBody Change input) {
        access.requireBranchPermission(user, tenant, branch, "settings.configure");
        access.requireIamManager(user, tenant);
        return features.configure(tenant, key, input.enabled(), input.revision());
    }

    record Change(@NotNull Boolean enabled, @NotNull @Min(0) Integer revision) { }
    record Workspace(List<TenantFeatureFlags.Flag> flags, boolean canConfigure) { }
}
