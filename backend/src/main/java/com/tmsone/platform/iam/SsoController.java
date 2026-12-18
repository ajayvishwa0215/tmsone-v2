package com.tmsone.platform.iam;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SsoController {
    private final SsoSettings settings;

    SsoController(SsoSettings settings) { this.settings = settings; }

    @GetMapping("/api/v1/auth/sso/status")
    ResponseEntity<Status> status() {
        var provider = settings.provider();
        var status = provider == null ? new Status(false, "", "", "")
            : new Status(true, provider.name(), SsoSettings.START, provider.redirect().toString());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(status);
    }

    record Status(boolean enabled, String providerName, String signInUrl, String callbackUrl) { }
}
