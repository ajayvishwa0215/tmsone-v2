package com.tmsone.platform.iam;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PasswordPolicyService {
    static final int MAXIMUM_BYTES = 72;
    private static final Policy PLATFORM_POLICY = new Policy(12, false, false, false, false);
    private static final RowMapper<Policy> POLICY_ROW = (rs, row) -> new Policy(rs.getInt(1),
        rs.getBoolean(2), rs.getBoolean(3), rs.getBoolean(4), rs.getBoolean(5));

    private final JdbcTemplate jdbc;

    public PasswordPolicyService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void validateForTenant(UUID tenantId, String password) {
        Policy policy = jdbc.queryForObject("""
            SELECT min_password_length, require_uppercase, require_lowercase, require_number, require_special
            FROM tenant_auth_policies WHERE tenant_id = ?
            """, POLICY_ROW, tenantId);
        validate(password, policy);
    }

    public void validateForAccount(UUID userId, String password) {
        Policy policy = jdbc.queryForObject("""
            SELECT coalesce(max(p.min_password_length), 12), coalesce(bool_or(p.require_uppercase), true),
                coalesce(bool_or(p.require_lowercase), true), coalesce(bool_or(p.require_number), true),
                coalesce(bool_or(p.require_special), false)
            FROM tenant_memberships m
            JOIN tenant_auth_policies p ON p.tenant_id = m.tenant_id
            JOIN tenants t ON t.id = m.tenant_id AND t.status = 'ACTIVE'
            WHERE m.user_id = ? AND m.status = 'ACTIVE'
            """, POLICY_ROW, userId);
        validate(password, policy);
    }

    void validateForPlatformAccount(String password) {
        validate(password, PLATFORM_POLICY);
    }

    private static void validate(String password, Policy policy) {
        if (password.getBytes(StandardCharsets.UTF_8).length > MAXIMUM_BYTES) {
            throw invalidPassword(policy, List.of("maximumBytes"), "Password must be no longer than 72 bytes");
        }
        List<String> keys = new ArrayList<>();
        List<String> requirements = new ArrayList<>();
        if (password.codePointCount(0, password.length()) < policy.minimumLength()) {
            keys.add("minimumLength");
            requirements.add("at least " + policy.minimumLength() + " characters");
        }
        if (policy.uppercase() && password.codePoints().noneMatch(Character::isUpperCase)) {
            keys.add("uppercase");
            requirements.add("an uppercase letter");
        }
        if (policy.lowercase() && password.codePoints().noneMatch(Character::isLowerCase)) {
            keys.add("lowercase");
            requirements.add("a lowercase letter");
        }
        if (policy.number() && password.codePoints().noneMatch(Character::isDigit)) {
            keys.add("number");
            requirements.add("a number");
        }
        if (policy.special() && password.codePoints().noneMatch(c -> !Character.isLetterOrDigit(c) && !Character.isWhitespace(c))) {
            keys.add("special");
            requirements.add("a special character");
        }
        if (!requirements.isEmpty()) {
            throw invalidPassword(policy, keys, "Password must include " + String.join(", ", requirements));
        }
    }

    private static ResponseStatusException invalidPassword(Policy policy, List<String> keys, String detail) {
        var error = new ResponseStatusException(HttpStatus.BAD_REQUEST, detail);
        error.getBody().setProperty("code", "PASSWORD_POLICY_VIOLATION");
        error.getBody().setProperty("requirements", keys);
        error.getBody().setProperty("minimumLength", policy.minimumLength());
        error.getBody().setProperty("maximumBytes", MAXIMUM_BYTES);
        return error;
    }

    private record Policy(int minimumLength, boolean uppercase, boolean lowercase, boolean number, boolean special) { }
}
