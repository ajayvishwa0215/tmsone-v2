package com.tmsone.platform.integrations;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/system")
class SystemDiagnosticsController {
    private final TenantAccess access;
    private final SystemDiagnostics diagnostics;

    SystemDiagnosticsController(TenantAccess access,SystemDiagnostics diagnostics) {
        this.access=access;
        this.diagnostics=diagnostics;
    }

    @GetMapping("/details")
    ResponseEntity<SystemDiagnostics.Health> details(@AuthenticationPrincipal CurrentUser user,
            @RequestParam(required=false) UUID tenant,@RequestParam(required=false) UUID branch) {
        if(!access.isPlatformAdmin(user))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Platform administrator access is required");
        if((tenant==null)!=(branch==null))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose both tenant and branch for branch queue totals");
        if(tenant!=null)access.requireBranchAccess(user,tenant,branch);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(diagnostics.read(user,tenant,branch));
    }
}
