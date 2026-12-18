package com.tmsone.platform.iam;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class PasswordRecoveryController {
    private final JdbcTemplate jdbc;
    private final TenantAccess access;
    private final PasswordEncoder encoder;
    private final PasswordPolicyService passwords;
    private final SecureRandom random = new SecureRandom();

    public PasswordRecoveryController(JdbcTemplate jdbc, TenantAccess access, PasswordEncoder encoder, PasswordPolicyService passwords) {
        this.jdbc = jdbc;
        this.access = access;
        this.encoder = encoder;
        this.passwords = passwords;
    }

    @PostMapping("/api/v1/tenants/{tenantId}/iam/password-recovery/{membershipId}")
    @Transactional
    public ResponseEntity<IssuedCode> issue(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
            @PathVariable UUID membershipId) {
        access.requireIamManager(actor, tenantId);
        Target target = jdbc.query("""
            SELECT u.id, u.username, u.is_platform_admin,
                (SELECT count(*) FROM tenant_memberships other
                 WHERE other.user_id = u.id AND other.status <> 'REMOVED') AS membership_count,
                EXISTS (SELECT 1 FROM membership_roles mr JOIN roles r ON r.tenant_id = mr.tenant_id AND r.id = mr.role_id
                        WHERE mr.tenant_id = m.tenant_id AND mr.membership_id = m.id
                          AND r.code IN ('TENANT_ADMIN', 'SUPERADMIN') AND r.locked_template AND r.system_template) AS tenant_admin
            FROM tenant_memberships m JOIN app_users u ON u.id = m.user_id
            WHERE m.id = ? AND m.tenant_id = ? AND m.status = 'ACTIVE' AND u.status IN ('ACTIVE', 'LOCKED')
            FOR UPDATE OF u, m
            """, rs -> rs.next() ? new Target(rs.getObject(1, UUID.class), rs.getString(2), rs.getBoolean(3),
                rs.getLong(4), rs.getBoolean(5)) : null, membershipId, tenantId);
        if (target == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "An active tenant membership is required for recovery");
        }
        if (target.platformAdmin() || (!access.isPlatformAdmin(actor) && (target.tenantAdmin() || target.membershipCount() > 1))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This account requires platform administrator recovery");
        }

        byte[] entropy = new byte[32];
        random.nextBytes(entropy);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
        invalidateCodes(target.id());
        IssuedCode issued = jdbc.queryForObject("""
            INSERT INTO password_recovery_codes(tenant_id, membership_id, user_id, token_digest, issued_by, expires_at)
            VALUES (?, ?, ?, ?, ?, now() + interval '15 minutes')
            RETURNING id, expires_at
            """, (rs, row) -> new IssuedCode(target.username(), code, rs.getObject(2, OffsetDateTime.class)),
            tenantId, membershipId, target.id(), digest(code), actor.id());
        audit(tenantId, actor.id(), target.id(), "iam.password_recovery.issued");
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(issued);
    }

    @PostMapping("/api/v1/auth/recovery/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void reset(@Valid @RequestBody ResetPassword input) {
        String digest = digest(input.code().strip());
        Recovery recovery = jdbc.query("""
            SELECT c.user_id, c.tenant_id, c.membership_id
            FROM password_recovery_codes c JOIN app_users u ON u.id = c.user_id
            WHERE c.token_digest = ? AND u.username_normalized = lower(?) AND c.consumed_at IS NULL
              AND c.expires_at > clock_timestamp() AND u.status IN ('ACTIVE','LOCKED') AND NOT u.is_platform_admin
            FOR UPDATE OF u
            """, rs -> rs.next() ? new Recovery(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class)) : null, digest, input.username().strip());
        if (recovery == null) throw invalidCode();

        // Recheck after the account lock so simultaneous requests cannot consume the same code.
        int consumed = jdbc.update("""
            UPDATE password_recovery_codes c SET consumed_at = clock_timestamp()
            WHERE c.token_digest = ? AND c.consumed_at IS NULL AND c.expires_at > clock_timestamp()
              AND c.membership_id = ? AND EXISTS (
                SELECT 1 FROM tenant_memberships m JOIN tenants t ON t.id = m.tenant_id
                JOIN app_users issuer ON issuer.id = c.issued_by AND issuer.status = 'ACTIVE'
                WHERE m.id = c.membership_id AND m.tenant_id = c.tenant_id AND m.user_id = c.user_id
                  AND m.status = 'ACTIVE' AND t.status = 'ACTIVE'
                  AND (issuer.is_platform_admin OR (
                      (SELECT count(*) FROM tenant_memberships other
                       WHERE other.user_id = c.user_id AND other.status <> 'REMOVED') = 1
                      AND NOT EXISTS (
                          SELECT 1 FROM membership_roles mr
                          JOIN roles r ON r.tenant_id = mr.tenant_id AND r.id = mr.role_id
                          WHERE mr.tenant_id = m.tenant_id AND mr.membership_id = m.id
                            AND r.code IN ('TENANT_ADMIN', 'SUPERADMIN') AND r.locked_template AND r.system_template
                      )
                      AND EXISTS (
                          SELECT 1 FROM tenant_memberships im
                          JOIN membership_roles mr ON mr.tenant_id = im.tenant_id AND mr.membership_id = im.id
                          JOIN roles r ON r.tenant_id = mr.tenant_id AND r.id = mr.role_id
                          WHERE im.tenant_id = t.id AND im.user_id = issuer.id AND im.status = 'ACTIVE'
                            AND r.code IN ('TENANT_ADMIN', 'SUPERADMIN') AND r.locked_template AND r.system_template
                      )
                  )))
            """, digest, recovery.membershipId());
        if (consumed != 1) throw invalidCode();
        passwords.validateForAccount(recovery.userId(), input.password());
        jdbc.update("""
            UPDATE app_users SET password_hash = ?, password_changed_at = now(), updated_at = now(),
                failed_login_count = 0, locked_until = NULL, status = 'ACTIVE', auth_revision = auth_revision + 1
            WHERE id = ?
            """, encoder.encode(input.password()), recovery.userId());
        invalidateCodes(recovery.userId());
        audit(recovery.tenantId(), recovery.userId(), recovery.userId(), "iam.password_recovery.completed");
    }

    private void invalidateCodes(UUID userId) {
        jdbc.update("UPDATE password_recovery_codes SET consumed_at = now() WHERE user_id = ? AND consumed_at IS NULL", userId);
    }

    private void audit(UUID tenantId, UUID actorId, UUID userId, String eventKey) {
        jdbc.update("""
            INSERT INTO audit_events(tenant_id, actor_user_id, event_key, entity_type, entity_id)
            VALUES (?, ?, ?, 'user', ?)
            """, tenantId, actorId, eventKey, userId.toString());
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }

    private static ResponseStatusException invalidCode() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Recovery code is invalid or expired");
    }

    private record Target(UUID id, String username, boolean platformAdmin, long membershipCount, boolean tenantAdmin) { }
    private record Recovery(UUID userId, UUID tenantId, UUID membershipId) { }
    public record IssuedCode(String username, String code, OffsetDateTime expiresAt) { }
    public record ResetPassword(@NotBlank @Size(max = 120) String username,
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String code, @NotBlank @Size(max = 72) String password) { }
}
