package com.tmsone.platform.iam;

import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/history")
class IamRecordHistoryController {
    private final TenantAccess access;
    private final IamRecordHistory history;

    IamRecordHistoryController(TenantAccess access, IamRecordHistory history) {
        this.access = access;
        this.history = history;
    }

    @GetMapping("/{type}/{id}")
    @Transactional(readOnly = true)
    ResponseEntity<IamRecordHistory.Page> read(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant,
            @PathVariable String type, @PathVariable UUID id, @RequestParam(required = false) String before) {
        IamRecordHistory.Kind kind;
        try {
            kind = IamRecordHistory.Kind.valueOf(type);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Record type has no history view");
        }
        boolean includeBranchGrants = false;
        if (kind == IamRecordHistory.Kind.TENANT && access.isPlatformAdmin(user)) {
            // Platform administrators can see tenant creation history for a suspended tenant.
            if (!tenant.equals(id)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Record not found");
        } else {
            var scope = access.grantsFor(user, tenant);
            var grants = scope.permissionKeys();
            includeBranchGrants = scope.canManageIam();
            boolean tenantSettings = kind == IamRecordHistory.Kind.TENANT && grants.contains("settings.view");
            if (!grants.contains("audit.history") || !(grants.contains("iam.view") || tenantSettings)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your role does not grant access to this history");
            }
        }
        if (kind == IamRecordHistory.Kind.AUTH_POLICY) access.requireIamManager(user, tenant);
        if (kind == IamRecordHistory.Kind.BRANCH) access.requireBranchAccess(user, tenant, id);
        if (history.snapshot(kind, tenant, id) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Record not found");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(history.read(kind, tenant, id, before, includeBranchGrants));
    }
}
