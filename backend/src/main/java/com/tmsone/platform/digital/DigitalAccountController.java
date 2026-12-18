package com.tmsone.platform.digital;

import com.tmsone.platform.iam.CurrentUser;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/digital")
class DigitalAccountController {
    private final DigitalAccess access;
    private final DigitalAccounts accounts;

    DigitalAccountController(DigitalAccess access, DigitalAccounts accounts) {
        this.access = access;
        this.accounts = accounts;
    }

    @GetMapping("/context")
    DigitalAccounts.Actor context(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        return accounts.actor(access.actor(user,tenantId,branchId),user.displayName());
    }

    @GetMapping("/partner-accounts")
    DigitalAccounts.Register accounts(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        access.requireManagement(user,tenantId,branchId);
        return accounts.register(access.actor(user,tenantId,branchId));
    }

    @PostMapping("/partner-accounts")
    @ResponseStatus(HttpStatus.CREATED)
    DigitalAccounts.Account create(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @Valid @RequestBody DigitalAccounts.Invite request) {
        access.requireManagement(user,tenantId,branchId);
        return accounts.create(access.actor(user,tenantId,branchId),request);
    }

    @PutMapping("/partner-accounts/{id}/status")
    DigitalAccounts.Account status(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @PathVariable UUID id, @Valid @RequestBody DigitalAccounts.Status request) {
        access.requireManagement(user,tenantId,branchId);
        return accounts.status(access.actor(user,tenantId,branchId),id,request);
    }
}
