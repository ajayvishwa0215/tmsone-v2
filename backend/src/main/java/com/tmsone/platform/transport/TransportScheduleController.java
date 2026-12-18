package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportScheduleTypes.*;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/transport/schedule-proposals")
class TransportScheduleController {
    private final TenantAccess access;
    private final TransportScheduling schedule;

    TransportScheduleController(TenantAccess access, TransportScheduling schedule) {
        this.access = access;
        this.schedule = schedule;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Proposal propose(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                     @Valid @RequestBody Input input) {
        return schedule.propose(scope(user,tenantId,branchId),user,input);
    }

    @PostMapping("/{id}/apply")
    Receipt apply(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                  @PathVariable UUID id) {
        return schedule.apply(scope(user,tenantId,branchId),user,id);
    }

    private TransportScope scope(CurrentUser user,UUID tenantId,UUID branchId) {
        access.requireBranchPermission(user,tenantId,branchId,"transport.view");
        access.requireBranchPermission(user,tenantId,branchId,"transport.create");
        return new TransportScope(tenantId,branchId,user.id());
    }
}
