package com.tmsone.platform.transport;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/transport/loads/{loadId}/reallocation")
public class LoadReallocationController {
    private final TenantAccess access;
    private final TransportLoadReallocation reallocations;

    LoadReallocationController(TenantAccess access, TransportLoadReallocation reallocations) {
        this.access = access;
        this.reallocations = reallocations;
    }

    @PostMapping("/preview")
    public TransportLoadReallocation.Preview preview(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId, @PathVariable UUID loadId,
            @Valid @RequestBody TransportLoadReallocation.Plan plan) {
        return reallocations.preview(writeScope(user, tenantId, branchId, plan), loadId, plan);
    }

    @PostMapping("/apply")
    public TransportLoadReallocation.Receipt apply(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId, @PathVariable UUID loadId,
            @Valid @RequestBody TransportLoadReallocation.Apply request) {
        return reallocations.apply(writeScope(user, tenantId, branchId, request.plan()), loadId, request);
    }

    @GetMapping("/history")
    public List<TransportLoadReallocation.Receipt> history(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId, @PathVariable UUID loadId) {
        access.requireBranchPermission(user, tenantId, branchId, "transport.view");
        return reallocations.history(new TransportScope(tenantId, branchId, user.id()), loadId);
    }

    private TransportScope writeScope(CurrentUser user, UUID tenant, UUID branch, TransportLoadReallocation.Plan plan) {
        access.requireBranchPermission(user, tenant, branch, "transport.update");
        if (plan.destination()==TransportLoadReallocation.Destination.NEW_LOAD) {
            access.requireBranchPermission(user, tenant, branch, "transport.create");
        }
        return new TransportScope(tenant, branch, user.id());
    }
}
