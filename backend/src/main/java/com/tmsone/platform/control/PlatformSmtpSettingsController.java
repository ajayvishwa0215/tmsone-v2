package com.tmsone.platform.control;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/system/smtp")
class PlatformSmtpSettingsController {
    private final TenantAccess access;
    private final OperationalSmtpSettings settings;

    PlatformSmtpSettingsController(TenantAccess access, OperationalSmtpSettings settings) {
        this.access = access;
        this.settings = settings;
    }

    @GetMapping
    ResponseEntity<OperationalSmtpSettings.View> read(@AuthenticationPrincipal CurrentUser user) {
        requireAdmin(user);
        return response(settings.view());
    }

    @PutMapping
    ResponseEntity<OperationalSmtpSettings.View> save(@AuthenticationPrincipal CurrentUser user,
            @Valid @RequestBody OperationalSmtpSettings.Input input) {
        requireAdmin(user);
        return response(settings.save(user, input));
    }

    @DeleteMapping
    ResponseEntity<OperationalSmtpSettings.View> reset(@AuthenticationPrincipal CurrentUser user, @RequestParam @Min(0) int revision) {
        requireAdmin(user);
        return response(settings.clear(user, revision));
    }

    private static ResponseEntity<OperationalSmtpSettings.View> response(OperationalSmtpSettings.View data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(data);
    }

    private void requireAdmin(CurrentUser user) {
        if (!access.isPlatformAdmin(user)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Platform administrator access is required");
        }
    }
}
