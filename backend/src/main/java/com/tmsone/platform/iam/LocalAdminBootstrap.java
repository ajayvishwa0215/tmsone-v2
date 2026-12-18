package com.tmsone.platform.iam;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Profile({"local", "staging"})
public class LocalAdminBootstrap implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final ConfigurableApplicationContext context;
    private final TransactionTemplate transactions;
    private final String username;
    private final String password;

    public LocalAdminBootstrap(JdbcTemplate jdbc, PasswordEncoder encoder, ConfigurableApplicationContext context,
            PlatformTransactionManager transactionManager,
            @Value("${tmsone.bootstrap.username:tmsone.admin}") String username,
            @Value("${tmsone.bootstrap.password}") String password) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.context = context;
        this.transactions = new TransactionTemplate(transactionManager);
        this.username = username;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (password == null || password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException("Set BOOTSTRAP_ADMIN_PASSWORD to at least 12 characters and at most 72 UTF-8 bytes.");
        }
        if (args.containsOption("reset-local-admin-password")) {
            if (!context.getEnvironment().matchesProfiles("local")) {
                throw new IllegalStateException("The local administrator reset command requires the local profile.");
            }
            transactions.executeWithoutResult(status -> reset());
            System.out.println("Local platform administrator password reset. Sign in with the updated .env password.");
            System.exit(SpringApplication.exit(context));
            return;
        }
        transactions.executeWithoutResult(status -> provision());
    }

    private void provision() {
        String displayName = "tmsOne.ai Administrator";
        jdbc.update("""
            INSERT INTO app_users (username, username_normalized, display_name, password_hash, status, is_platform_admin, password_changed_at)
            VALUES (?, lower(?), ?, ?, 'ACTIVE', true, now())
            ON CONFLICT (username_normalized) DO NOTHING
            """, username, username, displayName, encoder.encode(password));
        Boolean platformAdmin = jdbc.queryForObject("SELECT is_platform_admin FROM app_users WHERE username_normalized = lower(?)", Boolean.class, username);
        if (!Boolean.TRUE.equals(platformAdmin)) {
            throw new IllegalStateException("BOOTSTRAP_ADMIN_USERNAME belongs to an existing tenant user. Select a separate local administrator username.");
        }
    }

    private void reset() {
        UUID id = jdbc.query("""
            UPDATE app_users SET password_hash = ?, password_changed_at = now(), updated_at = now(),
                failed_login_count = 0, locked_until = NULL, status = 'ACTIVE', auth_revision = auth_revision + 1
            WHERE is_platform_admin AND username_normalized = lower(?) RETURNING id
            """, rs -> rs.next() ? rs.getObject("id", UUID.class) : null, encoder.encode(password), username);
        if (id == null) {
            throw new IllegalStateException("No platform administrator matches BOOTSTRAP_ADMIN_USERNAME.");
        }
        jdbc.update("""
            INSERT INTO audit_events(actor_user_id, event_key, entity_type, entity_id)
            VALUES (?, 'iam.local_admin.password_reset', 'user', ?)
            """, id, id.toString());
    }
}
