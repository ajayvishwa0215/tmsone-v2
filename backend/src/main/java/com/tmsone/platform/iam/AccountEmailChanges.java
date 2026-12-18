package com.tmsone.platform.iam;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class AccountEmailChanges {
    static final String MEMBER_UPDATED = "iam.member.email_updated";
    private final JdbcTemplate jdbc;

    AccountEmailChanges(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // The caller authorizes and locks the account in its transaction.
    String update(UUID actorId, UUID tenantId, UUID targetId, UUID membershipId, String current, Change request) {
        String next = normalized(request.email());
        if (Objects.equals(current, next)) return current;
        if (!Objects.equals(normalized(current), normalized(request.expectedEmail()))) {
            throw conflict("EMAIL_CHANGED", "This account email has changed. Reload it and try again.");
        }
        try {
            jdbc.update("UPDATE app_users SET email = ?, updated_at = now() WHERE id = ?", next, targetId);
        } catch (DuplicateKeyException error) {
            throw conflict("EMAIL_IN_USE", "This email address is already in use.");
        }
        jdbc.update("""
            INSERT INTO audit_events (tenant_id, actor_user_id, event_key, entity_type, entity_id, detail)
            VALUES (?, ?, ?, ?, ?, jsonb_build_object('emailConfigured', CAST(? AS boolean)))
            """, tenantId, actorId, membershipId == null ? "iam.account.email_updated" : MEMBER_UPDATED,
            membershipId == null ? "user" : "tenant_membership",
            (membershipId == null ? targetId : membershipId).toString(), next != null);
        return next;
    }

    private static ResponseStatusException conflict(String code, String message) {
        var error = new ResponseStatusException(HttpStatus.CONFLICT, message);
        error.getBody().setProperty("code", code);
        return error;
    }

    private static String normalized(String value) {
        return value == null || value.isBlank() ? null : value.strip().toLowerCase(Locale.ROOT);
    }

    record Change(@NotNull @Email @Pattern(regexp = "[^\\p{Cc}]*") @Size(max = 254) String email,
                  @Size(max = 254) String expectedEmail) {
        Change {
            if (email != null) email = email.strip();
        }
    }
}
