package com.tmsone.platform.iam;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AuthenticationAudit {
    private final JdbcTemplate jdbc;

    AuthenticationAudit(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void signIn(UUID account, String event, String outcome) {
        if ("SUCCESS".equals(outcome)) {
            jdbc.update("UPDATE app_users SET last_login_at=now() WHERE id=?", account);
        }
        // Deliberately store account IDs and outcomes only. Do not record secrets or form values.
        jdbc.update("""
            INSERT INTO audit_events(actor_user_id,event_key,entity_type,entity_id,outcome)
            VALUES (?,?,'authentication',?,?)
            """, account, event, account == null ? null : account.toString(), outcome);
    }
}
