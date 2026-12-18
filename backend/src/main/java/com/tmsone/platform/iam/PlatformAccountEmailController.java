package com.tmsone.platform.iam;

import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/auth/me/email")
class PlatformAccountEmailController {
    private final JdbcTemplate jdbc;
    private final TenantAccess access;
    private final AccountEmailChanges emailChanges;

    PlatformAccountEmailController(JdbcTemplate jdbc, TenantAccess access, AccountEmailChanges emailChanges) {
        this.jdbc = jdbc;
        this.access = access;
        this.emailChanges = emailChanges;
    }

    @GetMapping
    ResponseEntity<Contact> read(@AuthenticationPrincipal CurrentUser actor) {
        return contact(email(actor, false));
    }

    @PutMapping
    @Transactional
    ResponseEntity<Contact> update(@AuthenticationPrincipal CurrentUser actor, @Valid @RequestBody AccountEmailChanges.Change request) {
        String previous = email(actor, true);
        return contact(emailChanges.update(actor.id(), null, actor.id(), null, previous, request));
    }

    private String email(CurrentUser actor, boolean lock) {
        if (!access.isPlatformAdmin(actor)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Platform administrator access is required");
        }
        return jdbc.query("""
            SELECT email FROM app_users
            WHERE id = ? AND is_platform_admin AND status = 'ACTIVE' AND auth_revision = ?
            """ + (lock ? " FOR UPDATE" : ""), rs -> {
                if (!rs.next()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "This account is no longer active");
                return rs.getString(1);
            }, actor.id(), actor.authRevision());
    }

    private static ResponseEntity<Contact> contact(String email) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Contact(email));
    }

    record Contact(String email) { }
}
