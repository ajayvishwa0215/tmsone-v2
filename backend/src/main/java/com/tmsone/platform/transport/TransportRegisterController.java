package com.tmsone.platform.transport;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/transport")
class TransportRegisterController {
    private final TenantAccess access;
    private final TransportRegisters registers;

    TransportRegisterController(TenantAccess access, TransportRegisters registers) {
        this.access = access;
        this.registers = registers;
    }

    @GetMapping("/{kind:orders|trips|loads|tracking}/register")
    public Map<String, Object> register(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable String kind, @ModelAttribute TransportRegisters.Query query) {
        access.requireBranchPermission(user, tenantId, branchId, "transport.view");
        return registers.register(new TransportScope(tenantId, branchId, user.id()), TransportRegisters.Kind.fromPath(kind), query);
    }
}
