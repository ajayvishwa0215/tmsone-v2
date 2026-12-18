package com.tmsone.platform.iam;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class LoginSecurityPolicy {
    private static final String EFFECTIVE = """
        SELECT u.id,u.status,u.auth_revision,
            coalesce(p.attempts,5) AS attempts,
            coalesce(p.lockout,15) AS lockout,
            coalesce(p.idle,60) AS idle,
            coalesce(coalesce(u.password_changed_at,u.created_at)
                + make_interval(days=>p.expiry) <= now(),false) AS password_expired
        FROM app_users u
        LEFT JOIN LATERAL (
            SELECT min(a.max_failed_attempts) AS attempts,max(a.lockout_minutes) AS lockout,
                min(a.session_minutes) AS idle,min(a.password_expiry_days) AS expiry
            FROM tenant_memberships m
            JOIN tenants t ON t.id=m.tenant_id AND t.status='ACTIVE'
            JOIN tenant_auth_policies a ON a.tenant_id=m.tenant_id
            WHERE m.user_id=u.id AND m.status='ACTIVE'
        ) p ON true
        """;
    private static final Effective UNKNOWN = new Effective(null, "", 0, 5, 15, 60, false);
    private final JdbcTemplate jdbc;

    LoginSecurityPolicy(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Effective forLogin(String username) {
        return lookup("WHERE u.username_normalized=lower(?)", username);
    }

    Effective forSession(UUID id) {
        return lookup("WHERE u.id=?", id);
    }

    private Effective lookup(String condition, Object key) {
        return jdbc.query(EFFECTIVE + condition, rs -> rs.next() ? new Effective(
            rs.getObject("id", UUID.class), rs.getString("status"), rs.getLong("auth_revision"),
            rs.getInt("attempts"), rs.getInt("lockout"), rs.getInt("idle"), rs.getBoolean("password_expired")) : UNKNOWN, key);
    }

    record Effective(UUID accountId, String status, long revision, int attempts, int lockoutMinutes,
                     int sessionMinutes, boolean expiredPassword) {
        boolean allows(CurrentUser user) {
            return user.id().equals(accountId) && "ACTIVE".equals(status) && revision == user.authRevision();
        }
    }
}
