package com.tmsone.platform.iam;

import jakarta.servlet.http.HttpSession;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Serializes account replacement and seat admission across all API instances. */
@Service
public class ActiveAccountSessions {
    static final String LEASE_KEY = "tmsone.accountSessionLease";
    static final String DUPLICATE = "SESSION_ALREADY_ACTIVE";
    static final String FULL = "TENANT_USER_LIMIT_EXCEEDED";
    static final String EXPIRED = "SESSION_CONFIRMATION_EXPIRED";
    private static final int TENANT_LEASE_LOCK_NAMESPACE = 846731214;
    private final JdbcTemplate jdbc;

    ActiveAccountSessions(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public UUID start(CurrentUser user, UUID tenantId, UUID browserLease, UUID confirmedLease,
                      int idleMinutes, long now, long absoluteDeadline) {
        boolean platformAdmin = lockAccount(user);
        Lease active = stored(user.id(), user.authRevision());
        if (active != null && !active.id().equals(browserLease) && !active.id().equals(confirmedLease)) {
            throw new DuplicateLogin(active.id());
        }
        UUID seat = platformAdmin ? null : tenantId;
        if (!platformAdmin) reserveSeat(user, seat);
        UUID leaseId = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO active_account_sessions (account_id, lease_id, tenant_id, auth_revision, expires_at)
            VALUES (?,?,?,?,?)
            ON CONFLICT (account_id) DO UPDATE SET lease_id = EXCLUDED.lease_id, tenant_id = EXCLUDED.tenant_id,
                auth_revision = EXCLUDED.auth_revision, expires_at = EXCLUDED.expires_at
            """, user.id(), leaseId, seat, user.authRevision(), deadline(idleMinutes, now, absoluteDeadline));
        return leaseId;
    }

    @Transactional
    public void selectTenant(CurrentUser user, HttpSession session, UUID tenantId) {
        boolean platformAdmin = lockAccount(user);
        Lease active = stored(user.id(), user.authRevision());
        if (active == null || !active.id().equals(lease(session))) throw inactive();
        if (platformAdmin || tenantId.equals(active.tenantId())) return;
        reserveSeat(user, tenantId);
        int updated = jdbc.update("""
            UPDATE active_account_sessions SET tenant_id = ?
            WHERE account_id = ? AND lease_id = ? AND expires_at > clock_timestamp()
            """, tenantId, user.id(), active.id());
        if (updated == 0) throw inactive();
    }

    @Transactional
    public Lease adopt(CurrentUser user, HttpSession session, int idleMinutes, long now) {
        boolean platformAdmin = lockAccount(user);
        UUID legacyLease = UUID.nameUUIDFromBytes(session.getId().getBytes(StandardCharsets.UTF_8));
        Lease active = stored(user.id(), user.authRevision());
        if (active != null && active.id().equals(legacyLease)) {
            session.setAttribute(LEASE_KEY, legacyLease);
            return refresh(user, session, idleMinutes, now);
        }
        // An expired row also prevents an older, previously untracked browser from signing itself back in.
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM active_account_sessions WHERE account_id = ?)",
                Boolean.class, user.id()))) return null;
        UUID tenantId = platformAdmin ? null : selectedTenant(session);
        if (!platformAdmin) reserveSeat(user, tenantId);
        jdbc.update("""
            INSERT INTO active_account_sessions (account_id, lease_id, tenant_id, auth_revision, expires_at)
            VALUES (?,?,?,?,?)
            """, user.id(), legacyLease, tenantId, user.authRevision(),
            deadline(idleMinutes, now, RememberedSession.deadline(session)));
        session.setAttribute(LEASE_KEY, legacyLease);
        return new Lease(legacyLease, tenantId);
    }

    @Transactional
    public Lease refresh(CurrentUser user, HttpSession session, int idleMinutes, long now) {
        lockAccount(user);
        Lease active = stored(user.id(), user.authRevision());
        if (active == null || !active.id().equals(lease(session))) return null;
        if (active.tenantId() != null) lockTenant(active.tenantId(), true);
        return jdbc.query("""
            UPDATE active_account_sessions s SET expires_at = ?
            WHERE s.account_id = ? AND s.lease_id = ? AND s.auth_revision = ? AND s.expires_at > clock_timestamp()
              AND EXISTS (SELECT 1 FROM app_users u WHERE u.id=s.account_id AND u.status='ACTIVE'
                AND u.auth_revision=s.auth_revision AND u.is_platform_admin=(s.tenant_id IS NULL))
              AND (s.tenant_id IS NULL OR EXISTS (
                SELECT 1 FROM tenant_memberships m JOIN tenants t ON t.id=m.tenant_id AND t.status='ACTIVE'
                WHERE m.tenant_id=s.tenant_id AND m.user_id=s.account_id AND m.status='ACTIVE'
              ))
            RETURNING s.lease_id, s.tenant_id
            """, rs -> rs.next() ? new Lease(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)) : null,
            deadline(idleMinutes, now, RememberedSession.deadline(session)), user.id(), lease(session), user.authRevision());
    }

    void release(UUID accountId, UUID leaseId) {
        if (leaseId == null) return;
        jdbc.update("UPDATE active_account_sessions SET expires_at = clock_timestamp() WHERE account_id = ? AND lease_id = ?",
            accountId, leaseId);
    }

    void requireSeatForTenant(CurrentUser user, UUID leasedTenant, UUID requestedTenant) {
        if (Objects.equals(leasedTenant, requestedTenant) || user.platformAdmin()) return;
        // Uncapped organisations keep existing direct-API access for multi-organisation accounts.
        Boolean limited = jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT 1 FROM tenants t JOIN tenant_memberships m ON m.tenant_id=t.id AND m.status='ACTIVE'
                WHERE t.id=? AND t.status='ACTIVE' AND t.concurrent_user_limit IS NOT NULL AND m.user_id=?
            )
            """, Boolean.class, requestedTenant, user.id());
        if (Boolean.TRUE.equals(limited)) {
            throw problem("SELECT_TENANT_REQUIRED", "Select this organisation before accessing its workspace");
        }
    }

    private boolean lockAccount(CurrentUser user) {
        Boolean platformAdmin = jdbc.query("""
            SELECT is_platform_admin FROM app_users WHERE id=? AND auth_revision=? AND status='ACTIVE' FOR NO KEY UPDATE
            """, rs -> rs.next() ? rs.getBoolean(1) : null, user.id(), user.authRevision());
        if (platformAdmin == null) throw inactive();
        return platformAdmin;
    }

    private Lease stored(UUID accountId, long authRevision) {
        return jdbc.query("""
            SELECT lease_id, tenant_id FROM active_account_sessions
            WHERE account_id = ? AND auth_revision = ? AND expires_at > clock_timestamp()
            """, rs -> rs.next() ? new Lease(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)) : null,
            accountId, authRevision);
    }

    private void reserveSeat(CurrentUser user, UUID tenantId) {
        if (tenantId == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your account has no active tenant membership");
        lockTenant(tenantId, false);
        Seat seat = jdbc.query("""
            SELECT t.concurrent_user_limit FROM tenants t
            WHERE t.id=? AND t.status='ACTIVE' AND EXISTS (
                SELECT 1 FROM tenant_memberships m WHERE m.tenant_id=t.id AND m.user_id=? AND m.status='ACTIVE'
            ) FOR NO KEY UPDATE OF t
            """, rs -> rs.next() ? new Seat(rs.getObject(1, Integer.class)) : null, tenantId, user.id());
        if (seat == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have access to this tenant");
        if (seat.limit() == null) return;
        Lease existing = stored(user.id(), user.authRevision());
        if (existing != null && tenantId.equals(existing.tenantId())) return;
        Long occupied = jdbc.queryForObject("""
            SELECT count(*) FROM active_account_sessions s
            JOIN app_users u ON u.id=s.account_id AND u.status='ACTIVE' AND u.auth_revision=s.auth_revision
            JOIN tenant_memberships m ON m.tenant_id=s.tenant_id AND m.user_id=u.id AND m.status='ACTIVE'
            WHERE s.tenant_id=? AND s.account_id<>? AND s.expires_at > clock_timestamp() AND NOT u.is_platform_admin
            """, Long.class, tenantId, user.id());
        if (occupied != null && occupied >= seat.limit()) {
            throw problem(FULL, "User limit exceeded for this organisation. Try again when another user signs out.");
        }
    }

    private void lockTenant(UUID tenantId, boolean shared) {
        // Renewals run concurrently, but admission waits for any renewal that could preserve the last seat.
        String lock = shared ? "SELECT pg_advisory_xact_lock_shared(?,?)" : "SELECT pg_advisory_xact_lock(?,?)";
        jdbc.query(lock, rs -> null, TENANT_LEASE_LOCK_NAMESPACE, tenantId.hashCode());
    }

    static UUID lease(HttpSession session) {
        return session != null && session.getAttribute(LEASE_KEY) instanceof UUID id ? id : null;
    }

    static UUID selectedTenant(HttpSession session) {
        Object value = session.getAttribute(AuthController.TENANT_SESSION_KEY);
        return value instanceof String id && !id.isEmpty() ? UUID.fromString(id) : null;
    }

    static ResponseStatusException problem(String code, String detail) {
        var error = new ResponseStatusException(HttpStatus.CONFLICT, detail);
        error.getBody().setProperty("code", code);
        return error;
    }

    private static ResponseStatusException inactive() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Your sign-in session is no longer active");
    }

    private static Timestamp deadline(int idleMinutes, long now, long absoluteDeadline) {
        return Timestamp.from(Instant.ofEpochMilli(Math.min(now + idleMinutes * 60_000L, absoluteDeadline)));
    }

    record Lease(UUID id, UUID tenantId) { }

    private record Seat(Integer limit) { }

    static class DuplicateLogin extends ResponseStatusException {
        private final UUID activeLease;

        DuplicateLogin(UUID activeLease) {
            super(HttpStatus.CONFLICT, "You are already logged in on another device or browser. Sign out of that session and continue here?");
            this.activeLease = activeLease;
            getBody().setProperty("code", DUPLICATE);
        }

        UUID activeLease() { return activeLease; }

        UUID confirmationId() { return (UUID) getBody().getProperties().get("confirmationId"); }
    }
}
