package com.tmsone.platform.integrations;

import static com.tmsone.platform.integrations.GeoModels.*;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/branches/{branch}/maps")
class GeoProviderController {
    private final TenantAccess access;
    private final GeoProviderSettings settings;
    private final GeoRoutingProvider provider;
    GeoProviderController(TenantAccess access,GeoProviderSettings settings,GeoRoutingProvider provider) {
        this.access=access;
        this.settings=settings;
        this.provider=provider;
    }
    @GetMapping
    Status status(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch) {
        try {
            access.requireBranchPermission(user,tenant,branch,"transport.view");
        } catch (org.springframework.web.server.ResponseStatusException denial) {
            if (denial.getStatusCode().value()!=403) throw denial;
            access.requireBranchPermission(user,tenant,branch,"integrations.view");
        }
        return settings.status(tenant,branch);
    }
    @PutMapping
    Status set(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,@Valid @RequestBody Settings input) {
        manage(user,tenant,branch);
        return settings.save(tenant,branch,user.id(),input);
    }
    @PostMapping("/check")
    Check check(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch) {
        manage(user,tenant,branch);
        return provider.check();
    }
    @PostMapping("/geocode")
    List<Place> geocode(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
            @Valid @RequestBody Search input) {
        access.requireBranchPermission(user,tenant,branch,"transport.view");
        settings.requireGeocoding(tenant,branch);
        return provider.search(input.address(),input.language());
    }
    @PostMapping("/matrix")
    Matrix matrix(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
            @Valid @RequestBody Request request) {
        access.requireBranchPermission(user,tenant,branch,"transport.view");
        settings.requireRouting(tenant,branch);
        return provider.matrix(request.points(),request.truck());
    }
    @PostMapping("/directions")
    Directions directions(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
            @Valid @RequestBody Request request) {
        access.requireBranchPermission(user,tenant,branch,"transport.view");
        settings.requireRouting(tenant,branch);
        return provider.directions(request.points(),request.truck());
    }
    private void manage(CurrentUser user,UUID tenant,UUID branch) {
        access.requireBranchPermission(user,tenant,branch,"integrations.view");
        access.requireBranchPermission(user,tenant,branch,"integrations.configure");
    }
}
