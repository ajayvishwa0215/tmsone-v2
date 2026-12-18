package com.tmsone.platform.control;

import com.tmsone.platform.control.OperationalEmailAlerts.EventType;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/operational-email")
class OperationalEmailController {
    private final TenantAccess access;
    private final OperationalEmailAlerts email;

    OperationalEmailController(TenantAccess access, OperationalEmailAlerts email) {
        this.access = access;
        this.email = email;
    }

    @GetMapping("/settings")
    OperationalEmailAlerts.Settings settings(@AuthenticationPrincipal CurrentUser user,
                                             @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        requireManager(user, tenantId, branchId);
        return email.settings(tenantId);
    }

    @PutMapping("/settings")
    OperationalEmailAlerts.Settings configure(@AuthenticationPrincipal CurrentUser user,
                                              @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                              @Valid @RequestBody SettingsChange input) {
        requireManager(user, tenantId, branchId);
        return email.configure(user, tenantId, input.revision(), input.events());
    }

    @GetMapping("/preferences")
    OperationalEmailAlerts.Preferences preferences(@AuthenticationPrincipal CurrentUser user,
                                                   @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        access.requireBranchAccess(user, tenantId, branchId);
        return email.preferences(user, tenantId);
    }

    @PutMapping("/preferences")
    OperationalEmailAlerts.Preferences configurePreferences(@AuthenticationPrincipal CurrentUser user,
                                                            @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                                            @Valid @RequestBody PreferencesChange input) {
        access.requireBranchAccess(user, tenantId, branchId);
        return email.configurePreferences(user, tenantId, input.enabled(), input.locale());
    }

    @PostMapping("/test")
    Map<String, String> test(@AuthenticationPrincipal CurrentUser user,
                             @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        requireManager(user, tenantId, branchId);
        email.test(user, tenantId);
        return Map.of("status", "sent");
    }

    private void requireManager(CurrentUser user, UUID tenantId, UUID branchId) {
        access.requireBranchPermission(user, tenantId, branchId, "settings.configure");
        access.requireIamManager(user, tenantId);
    }

    record SettingsChange(@NotNull @Min(0) Integer revision,
                          @NotNull @Size(max=3) List<@NotNull EventType> events) { }
    record PreferencesChange(@NotNull Boolean enabled, @NotNull @Pattern(regexp="en|ar") String locale) { }
}
