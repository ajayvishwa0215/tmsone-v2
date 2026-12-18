package com.tmsone.platform.iam;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class AccountPasswordChanges {
    static final String CHANGED = "iam.password.changed";
    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final PasswordPolicyService policies;
    private final LoginThrottle throttle;

    AccountPasswordChanges(JdbcTemplate jdbc, PasswordEncoder encoder, PasswordPolicyService policies, LoginThrottle throttle) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.policies = policies;
        this.throttle = throttle;
    }

    @Transactional
    public void change(CurrentUser user, UUID leaseId, String currentPassword, String newPassword,
                       LoginSecurityPolicy.Effective effective) {
        var account = jdbc.query("""
            SELECT password_hash, is_platform_admin FROM app_users
            WHERE id = ? AND status = 'ACTIVE' AND auth_revision = ?
            FOR NO KEY UPDATE
            """, rs -> rs.next() ? new Account(rs.getString(1), rs.getBoolean(2)) : null, user.id(), user.authRevision());
        if (account == null || leaseId == null) throw inactiveSession();

        // Recheck and lock the lease under the same account lock as session replacement.
        var scope = jdbc.query("""
            SELECT tenant_id FROM active_account_sessions
            WHERE account_id = ? AND lease_id = ? AND auth_revision = ? AND expires_at > clock_timestamp()
            FOR UPDATE
            """, rs -> rs.next() ? new SessionScope(rs.getObject(1, UUID.class)) : null, user.id(), leaseId, user.authRevision());
        if (scope == null || account.platformAdmin() != (scope.tenantId() == null)) throw inactiveSession();

        if (currentPassword.getBytes(StandardCharsets.UTF_8).length > PasswordPolicyService.MAXIMUM_BYTES
                || !encoder.matches(currentPassword, account.passwordHash())) {
            throw error(HttpStatus.BAD_REQUEST, "CURRENT_PASSWORD_INCORRECT", "The current password is incorrect");
        }
        throttle.currentPasswordVerified(user.username(), effective);
        if (account.platformAdmin()) policies.validateForPlatformAccount(newPassword);
        else policies.validateForAccount(user.id(), newPassword);
        if (encoder.matches(newPassword, account.passwordHash())) {
            throw error(HttpStatus.BAD_REQUEST, "PASSWORD_REUSED", "Choose a password different from your current password");
        }

        jdbc.update("""
            UPDATE app_users SET password_hash = ?, password_changed_at = now(), updated_at = now(),
                failed_login_count = 0, locked_until = NULL, auth_revision = auth_revision + 1
            WHERE id = ?
            """, encoder.encode(newPassword), user.id());
        jdbc.update("""
            UPDATE active_account_sessions SET expires_at = clock_timestamp() WHERE account_id = ?
            """, user.id());
        jdbc.update("""
            UPDATE password_recovery_codes SET consumed_at = now() WHERE user_id = ? AND consumed_at IS NULL
            """, user.id());
        jdbc.update("""
            INSERT INTO audit_events (tenant_id, actor_user_id, event_key, entity_type, entity_id)
            VALUES (?, ?, ?, 'user', ?)
            """, scope.tenantId(), user.id(), CHANGED, user.id().toString());
    }

    static ResponseStatusException inactiveSession() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Your sign-in session is no longer active");
    }

    static ResponseStatusException error(HttpStatus status, String code, String detail) {
        var error = new ResponseStatusException(status, detail);
        error.getBody().setProperty("code", code);
        return error;
    }

    private record Account(String passwordHash, boolean platformAdmin) { }
    private record SessionScope(UUID tenantId) { }
}
