package com.tmsone.platform.iam;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
public class DatabaseUserDetailsService implements UserDetailsService {
    private final JdbcTemplate jdbc;

    public DatabaseUserDetailsService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public CurrentUser loadUserByUsername(String username) throws UsernameNotFoundException {
        CurrentUser user = jdbc.query("""
            SELECT id, username, display_name, password_hash, is_platform_admin, status, auth_revision
            FROM app_users WHERE username_normalized = lower(?)
            """, rs -> rs.next() ? new CurrentUser(rs.getObject("id", java.util.UUID.class),
                rs.getString("username"), rs.getString("display_name"), rs.getString("password_hash"),
                rs.getBoolean("is_platform_admin"), rs.getString("status"), rs.getLong("auth_revision")) : null, username);
        if (user == null) throw new UsernameNotFoundException("User not found");
        return user;
    }
}
