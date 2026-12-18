package com.tmsone.platform.control;

import com.tmsone.platform.iam.CurrentUser;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OperationalSmtpSettings {
    private final JdbcTemplate jdbc;
    private final SmtpPasswordCipher cipher;
    private final Relay deployed;
    private final String deploymentPassword;

    OperationalSmtpSettings(JdbcTemplate jdbc, SmtpPasswordCipher cipher,
        @Value("${TMSONE_SMTP_HOST:}") String host,
        @Value("${TMSONE_SMTP_PORT:587}") int port,
        @Value("${TMSONE_SMTP_FROM:}") String from,
        @Value("${TMSONE_SMTP_SECURITY:STARTTLS}") String security,
        @Value("${TMSONE_SMTP_USERNAME:}") String username,
        @Value("${TMSONE_SMTP_PASSWORD:}") String password
    ) {
        this.jdbc = jdbc;
        this.cipher = cipher;
        deploymentPassword = password;
        if (host.isBlank()) {
            deployed = null;
            return;
        }
        try {
            var mode = Security.valueOf(security.strip().toUpperCase(Locale.ROOT));
            if (OperationalMailRelay.address(from) == null || port < 1 || port > 65535
                    || username.isBlank() != password.isBlank() || mode == Security.NONE && !username.isBlank()) {
                throw new IllegalArgumentException();
            }
            deployed = new Relay(host.strip().toLowerCase(Locale.ROOT), port, from.strip(), mode, username);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalStateException("Operational SMTP settings are invalid");
        }
    }

    View view() {
        return view(read(false));
    }

    boolean configured() {
        var current = read(false);
        return current.relay() == null ? deployed != null : current.ciphertext() == null || cipher.available();
    }

    Connection connection() {
        var current = read(false);
        if (current.relay() == null) return deployed == null ? null : new Connection(deployed, deploymentPassword);
        return new Connection(current.relay(), current.ciphertext() == null ? "" : cipher.open(current.ciphertext()));
    }

    @Transactional
    public View save(CurrentUser actor, Input input) {
        String host = input.host().strip().toLowerCase(Locale.ROOT);
        String username = input.username() == null ? "" : input.username().strip();
        String password = input.password();
        var from = OperationalMailRelay.address(input.from());
        if (!validHost(host)) throw badRequest("Enter a valid SMTP hostname or IP address");
        if (from == null || from.getPersonal() != null || !from.getAddress().equals(input.from().strip())) {
            throw badRequest("Enter a valid sender email address");
        }
        if (username.codePoints().anyMatch(Character::isISOControl)
                || password != null && (password.length() > 512 || password.codePoints().anyMatch(Character::isISOControl))) {
            throw badRequest("Enter valid SMTP credentials");
        }
        if (input.security() == Security.NONE && !username.isEmpty()) {
            throw badRequest("SMTP authentication requires STARTTLS or TLS");
        }
        if (username.isEmpty() && password != null && !password.isEmpty()) {
            throw badRequest("An SMTP username is required when a password is supplied");
        }

        var current = checked(input.revision());
        var relay = new Relay(host, input.port(), from.getAddress(), input.security(), username);
        byte[] secret = credentials(relay, password, current);
        if (relay.equals(current.relay()) && secret == current.ciphertext()) return view(current);

        int revision = current.revision() + 1;
        jdbc.update("""
            UPDATE platform_smtp_settings
            SET host=?, port=?, from_address=?, security=?, username=?, password_cipher=?, revision=?
            WHERE singleton
            """, relay.host(), relay.port(), relay.from(), relay.security().name(), relay.username(), secret, revision);
        audit(actor, "settings.platform_smtp.updated", current.revision(), revision, Source.GLOBAL_SETTINGS, relay.security(), secret != null);
        return view(new Stored(relay, secret, revision));
    }

    @Transactional
    public View clear(CurrentUser actor, int expectedRevision) {
        var current = checked(expectedRevision);
        if (current.relay() == null) return view(current);
        int revision = current.revision() + 1;
        jdbc.update("""
            UPDATE platform_smtp_settings SET host=NULL, port=NULL, from_address=NULL, security=NULL,
                username=NULL, password_cipher=NULL, revision=?
            WHERE singleton
            """, revision);
        var effective = view(new Stored(null, null, revision));
        audit(actor, "settings.platform_smtp.reset", current.revision(), revision, effective.source(),
            effective.security(), effective.passwordConfigured());
        return effective;
    }

    private byte[] credentials(Relay relay, String password, Stored current) {
        if (relay.username().isEmpty()) return null;
        if (!cipher.available()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The deployment must configure the SMTP credential encryption key");
        }
        if (password != null && !password.isEmpty()) return cipher.seal(password);
        if (relay.sameLogin(current.relay()) && current.ciphertext() != null) return current.ciphertext();
        if (current.relay() == null && relay.sameLogin(deployed) && !deploymentPassword.isBlank()) {
            return cipher.seal(deploymentPassword);
        }
        throw badRequest("Enter the SMTP password for this relay and username");
    }

    private Stored checked(int expectedRevision) {
        var value = read(true);
        if (value.revision() != expectedRevision) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "SMTP settings changed. Reload them and try again");
        }
        return value;
    }

    private Stored read(boolean lock) {
        return jdbc.queryForObject("""
            SELECT host, port, from_address, security, username, password_cipher, revision
            FROM platform_smtp_settings WHERE singleton
            """ + (lock ? " FOR UPDATE" : ""), (row, index) -> {
                String host = row.getString("host");
                var relay = host == null ? null : new Relay(host, row.getInt("port"), row.getString("from_address"),
                    Security.valueOf(row.getString("security")), row.getString("username"));
                return new Stored(relay, row.getBytes("password_cipher"), row.getInt("revision"));
            });
    }

    private View view(Stored stored) {
        Source source = stored.relay() != null ? Source.GLOBAL_SETTINGS : deployed != null ? Source.DEPLOYMENT : Source.UNCONFIGURED;
        Relay relay = stored.relay() == null ? deployed : stored.relay();
        if (relay == null) return new View("", 587, "", Security.STARTTLS, "", false, source, cipher.available(), stored.revision());
        boolean hasPassword = stored.relay() != null ? stored.ciphertext() != null : !deploymentPassword.isBlank();
        return new View(relay.host(), relay.port(), relay.from(), relay.security(), relay.username(),
            hasPassword, source, cipher.available(), stored.revision());
    }

    private void audit(CurrentUser actor, String event, int before, int after, Source source, Security security, boolean passwordConfigured) {
        jdbc.update("""
            INSERT INTO audit_events(actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (?,?,'platform_smtp_settings','smtp',
                jsonb_build_object('previousRevision', CAST(? AS integer), 'revision', CAST(? AS integer),
                    'source', CAST(? AS text), 'security', CAST(? AS text), 'passwordConfigured', CAST(? AS boolean)))
            """, actor.id(), event, before, after, source.name(), security.name(), passwordConfigured);
    }

    private static boolean validHost(String host) {
        if (host.contains(":") && host.matches("[0-9a-f:.]+")) {
            try {
                // A colon plus these literal characters cannot trigger a hostname lookup.
                InetAddress.getByName(host);
                return true;
            } catch (UnknownHostException invalid) {
                return false;
            }
        }
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        if (host.length() > 253) return false;
        for (String label : host.split("\\.", -1)) {
            if (!label.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")) return false;
        }
        return true;
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    enum Security { STARTTLS, TLS, NONE }
    enum Source { GLOBAL_SETTINGS, DEPLOYMENT, UNCONFIGURED }

    record Relay(String host, int port, String from, Security security, String username) {
        boolean sameLogin(Relay another) {
            return another != null && host.equals(another.host) && port == another.port
                && security == another.security && username.equals(another.username);
        }
    }
    record Connection(Relay relay, String password) {
        @Override public String toString() { return "SMTP connection"; }
    }
    private record Stored(Relay relay, byte[] ciphertext, int revision) {}
    record View(String host, int port, String from, Security security, String username, boolean passwordConfigured,
                Source source, boolean canStorePassword, int revision) {}
    record Input(@NotBlank @Size(max = 253) String host, @NotNull @Min(1) @Max(65535) Integer port,
                 @NotBlank @Size(max = 254) String from, @NotNull Security security, @Size(max = 254) String username,
                 String password, @NotNull @Min(0) Integer revision) {
        @Override public String toString() { return "SMTP settings input"; }
    }
}
