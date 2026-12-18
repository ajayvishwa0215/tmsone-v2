package com.tmsone.platform.settings;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/branches/{branch}/settings/operating")
class OperatingSettingsController {
    private final TenantAccess access;
    private final OperatingSettings settings;

    OperatingSettingsController(TenantAccess access, OperatingSettings settings) {
        this.access=access;
        this.settings=settings;
    }

    @GetMapping
    Workspace workspace(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch) {
        access.requireBranchPermission(user,tenant,branch,"settings.view");
        var grants=access.grantsFor(user,tenant);
        return new Workspace(settings.organization(tenant),settings.defaults(tenant,branch),grants.canManageIam());
    }

    @PutMapping("/organization")
    OperatingSettings.Organization organization(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
            @Valid @RequestBody OperatingSettings.Organization input) {
        access.requireBranchPermission(user,tenant,branch,"settings.configure");
        access.requireIamManager(user,tenant);
        return settings.saveOrganization(tenant,user.id(),input);
    }

    @PutMapping("/branch")
    OperatingSettings.Defaults branch(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
            @Valid @RequestBody OperatingSettings.Defaults input) {
        access.requireBranchPermission(user,tenant,branch,"settings.configure");
        return settings.saveDefaults(tenant,branch,user.id(),input,access.grantsFor(user,tenant).canManageIam());
    }

    record Workspace(OperatingSettings.Organization organization,OperatingSettings.Defaults defaults,boolean canManageIam) { }
}
