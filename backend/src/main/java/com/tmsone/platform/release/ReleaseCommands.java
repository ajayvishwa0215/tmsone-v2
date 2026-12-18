package com.tmsone.platform.release;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Locale;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

public final class ReleaseCommands {
    private ReleaseCommands() { }

    public static boolean run(String[] arguments) {
        if (arguments.length != 1) return false;
        return switch (arguments[0]) {
            case "--release-migrate" -> { migrate(); yield true; }
            case "--release-first-admin" -> { provision(); yield true; }
            default -> false;
        };
    }

    private static void migrate() {
        var flyway = Flyway.configure().dataSource(variable("SPRING_DATASOURCE_URL"), "tmsone_migrator", secret("migration_password"))
            .locations("classpath:db/migration").cleanDisabled(true).callbacks(new EmptyCustomerDatabase()).load();
        flyway.migrate();
        flyway.validate();
    }

    private static void provision() {
        String username = variable("TMSONE_FIRST_ADMIN_USER");
        String normalized = username.toLowerCase(Locale.ROOT);
        String password = secret("first_admin_password");
        if (!username.matches("[A-Za-z0-9][A-Za-z0-9._@-]{2,119}")
                || normalized.contains(".staging.") || normalized.endsWith(".staging")
                || password.length()<16 || password.getBytes(StandardCharsets.UTF_8).length>72) {
            throw new IllegalStateException("Use a named administrator and a password between 16 characters and 72 UTF-8 bytes");
        }
        String hash = new BCryptPasswordEncoder(12).encode(password);
        try (var db = DriverManager.getConnection(variable("SPRING_DATASOURCE_URL"),"tmsone_app",secret("spring.datasource.password"))) {
            db.setAutoCommit(false);
            try (var lock = db.createStatement()) {
                lock.execute("SELECT pg_advisory_xact_lock(547383296125303402)");
            }
            try (var write = db.prepareStatement("""
                WITH created AS (
                    INSERT INTO app_users(username,username_normalized,display_name,password_hash,status,is_platform_admin,password_changed_at)
                    SELECT ?,?,? ,?,'ACTIVE',true,now()
                    WHERE NOT EXISTS (SELECT 1 FROM app_users WHERE is_platform_admin)
                    RETURNING id
                )
                INSERT INTO audit_events(actor_user_id,event_key,entity_type,entity_id)
                SELECT id,'iam.platform_admin.provisioned','user',id::text FROM created
                """)) {
                write.setString(1,username);
                write.setString(2,normalized);
                write.setString(3,username);
                write.setString(4,hash);
                if (write.executeUpdate()!=1) throw new IllegalStateException("A platform administrator already exists");
            }
            db.commit();
        } catch (SQLException failure) {
            throw new IllegalStateException("Could not provision a platform administrator in the prepared database",failure);
        }
        System.out.println("First platform administrator created.");
    }

    private static String variable(String name) {
        String value = System.getenv(name);
        if (value==null || value.isBlank()) throw new IllegalStateException("Missing release setting " + name);
        return value.strip();
    }

    private static String secret(String filename) {
        try {
            String value = Files.readString(Path.of("/run/secrets", filename)).strip();
            if (!value.isEmpty()) return value;
        } catch (IOException failure) {
            throw new IllegalStateException("Could not read release secret " + filename,failure);
        }
        throw new IllegalStateException("Empty release secret " + filename);
    }

    private static final class EmptyCustomerDatabase implements Callback {
        @Override public boolean supports(Event event, Context context) {
            return event==Event.BEFORE_EACH_MIGRATE && context.getMigrationInfo()!=null
                && "3".equals(context.getMigrationInfo().getVersion().getVersion());
        }

        @Override public boolean canHandleInTransaction(Event event, Context context) { return true; }

        @Override public String getCallbackName() { return "Customer database initialization"; }

        @Override public void handle(Event event, Context context) {
            try (var sql = context.getConnection().createStatement()) {
                // At V2 only the initial IAM fixtures exist. Later sample inserts select those tenant IDs.
                String sampleTenants = "SELECT t.id FROM tenants t JOIN tenant_groups g ON g.id=t.group_id "
                    + "WHERE g.code='TMSONE-DEMO' AND t.code IN ('GULF-TRANS','DESERT-LINE')";
                try (var records = sql.executeQuery("SELECT EXISTS(SELECT 1 FROM tenant_memberships) "
                        + "OR EXISTS (SELECT 1 FROM app_users)")) {
                    records.next();
                    if (records.getBoolean(1)) throw new FlywayException("Use a fresh customer database for initial release migration");
                }
                for (String table : new String[] {"role_permissions","roles","tenant_auth_policies","branches"}) {
                    sql.executeUpdate("DELETE FROM " + table + " WHERE tenant_id IN (" + sampleTenants + ")");
                }
                sql.executeUpdate("DELETE FROM tenants WHERE id IN (" + sampleTenants + ")");
                sql.executeUpdate("DELETE FROM tenant_groups WHERE code='TMSONE-DEMO'");
            } catch (SQLException failure) {
                throw new FlywayException("Could not initialize the empty customer database",failure);
            }
        }
    }
}
