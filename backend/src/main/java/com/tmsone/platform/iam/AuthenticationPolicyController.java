package com.tmsone.platform.iam;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/iam/authentication-policy")
class AuthenticationPolicyController {
    private final JdbcTemplate jdbc;
    private final TenantAccess access;
    private final IamRecordHistory history;

    AuthenticationPolicyController(JdbcTemplate jdbc, TenantAccess access, IamRecordHistory history) {
        this.jdbc = jdbc;
        this.access = access;
        this.history = history;
    }

    @GetMapping
    Policy get(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId) {
        access.requireIamManager(user, tenantId);
        return read(tenantId);
    }

    @PutMapping
    @Transactional
    Policy update(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @Valid @RequestBody Policy input) {
        access.requireIamManager(user, tenantId);
        jdbc.queryForObject("SELECT tenant_id FROM tenant_auth_policies WHERE tenant_id=? FOR UPDATE", UUID.class, tenantId);
        String before = history.snapshot(IamRecordHistory.Kind.AUTH_POLICY, tenantId, tenantId);
        jdbc.update("""
            UPDATE tenant_auth_policies SET min_password_length=?,require_uppercase=?,require_lowercase=?,
                require_number=?,require_special=?,password_expiry_days=?,max_failed_attempts=?,
                lockout_minutes=?,session_minutes=?,updated_at=now()
            WHERE tenant_id=?
            """, input.minimumLength(), input.uppercase(), input.lowercase(), input.number(), input.special(),
                input.expiryDays(), input.attempts(), input.lockoutMinutes(), input.sessionMinutes(), tenantId);
        UUID activityId = jdbc.queryForObject("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id)
            VALUES (?,?,'iam.authentication_policy.updated','tenant',?) RETURNING id
            """, UUID.class, tenantId, user.id(), tenantId.toString());
        history.capture(user, IamRecordHistory.Kind.AUTH_POLICY, tenantId, tenantId,
            "iam.authentication_policy.updated", activityId, before);
        return read(tenantId);
    }

    private Policy read(UUID tenantId) {
        return jdbc.queryForObject("""
            SELECT min_password_length,require_uppercase,require_lowercase,require_number,require_special,
                password_expiry_days,max_failed_attempts,lockout_minutes,session_minutes
            FROM tenant_auth_policies WHERE tenant_id=?
            """, (rs, row) -> new Policy(rs.getInt(1), rs.getBoolean(2), rs.getBoolean(3), rs.getBoolean(4),
                rs.getBoolean(5), rs.getObject(6, Integer.class), rs.getInt(7), rs.getInt(8), rs.getInt(9)), tenantId);
    }

    record Policy(@Min(8) @Max(64) int minimumLength, @NotNull Boolean uppercase, @NotNull Boolean lowercase,
                  @NotNull Boolean number, @NotNull Boolean special, @Min(1) @Max(730) Integer expiryDays,
                  @Min(3) @Max(20) int attempts, @Min(1) @Max(1440) int lockoutMinutes,
                  @Min(5) @Max(1440) int sessionMinutes) { }
}
