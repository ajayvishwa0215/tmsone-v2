package com.tmsone.platform.control;

import static com.tmsone.platform.settings.TenantFeatureFlags.Feature.OPERATIONAL_EMAIL_ALERTS;

import com.tmsone.platform.database.DatabaseScope;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import com.tmsone.platform.settings.TenantFeatureFlags;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class OperationalEmailAlerts {
    private static final Logger LOG = LoggerFactory.getLogger(OperationalEmailAlerts.class);
    private static final String ACTIVE_INTERNAL_ACCOUNT = """
        AND u.status='ACTIVE' AND (u.is_platform_admin OR EXISTS (
            SELECT 1 FROM tenant_memberships m
            WHERE m.tenant_id=? AND m.user_id=u.id AND m.status='ACTIVE'
              AND NOT EXISTS (SELECT 1 FROM tmsone_partner_membership(m.tenant_id,m.id))
        ))
        """;
    private static final Set<String> OPERATIONAL_PERMISSIONS = Set.of("transport.view", "fleet.view");

    private final JdbcTemplate jdbc;
    private final TenantAccess access;
    private final TenantFeatureFlags features;
    private final ControlTowerAlerts alerts;
    private final OperationalMailRelay relay;

    OperationalEmailAlerts(JdbcTemplate jdbc, TenantAccess access, TenantFeatureFlags features,
                           ControlTowerAlerts alerts, OperationalMailRelay relay) {
        this.jdbc = jdbc;
        this.access = access;
        this.features = features;
        this.alerts = alerts;
        this.relay = relay;
    }

    enum EventType {
        DELAYED_TRIP("transport.view", "Delayed trip", "رحلة متأخرة"),
        MISSING_POD("transport.view", "Proof of delivery missing", "إثبات التسليم مفقود"),
        COMPLIANCE_DUE("fleet.view", "Compliance due", "استحقاق امتثال");

        private final String permission;
        private final String english;
        private final String arabic;

        EventType(String permission, String english, String arabic) {
            this.permission = permission;
            this.english = english;
            this.arabic = arabic;
        }

        String label(boolean ar) { return ar ? arabic : english; }
    }

    record Settings(boolean relayConfigured, int revision, List<EventType> events) { }
    record Preferences(boolean enabled, String locale, boolean canReceive) { }
    private record Recipient(CurrentUser user, String email, String locale) { }
    private record Branch(UUID tenant, UUID id, String code, ZoneId timezone, String currency) { }

    Settings settings(UUID tenant) {
        return settings(tenant, false);
    }

    private Settings settings(UUID tenant, boolean lock) {
        return jdbc.query("""
            SELECT revision, array_to_string(event_types, ',') FROM operational_email_settings WHERE tenant_id=?
            """ + (lock ? " FOR UPDATE" : ""), rs -> {
                if (!rs.next()) return new Settings(relay.configured(), 0, List.of());
                String events = rs.getString(2);
                return new Settings(relay.configured(), rs.getInt(1), events.isBlank() ? List.of() :
                    Arrays.stream(events.split(",")).map(EventType::valueOf).toList());
            }, tenant);
    }

    @Transactional
    public Settings configure(CurrentUser actor, UUID tenant, int revision, List<EventType> events) {
        jdbc.update("INSERT INTO operational_email_settings(tenant_id) VALUES (?) ON CONFLICT DO NOTHING", tenant);
        Settings current = settings(tenant, true);
        if (revision != current.revision()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email settings changed. Reload and try again.");
        }
        List<EventType> normalized = Arrays.stream(EventType.values()).filter(events::contains).toList();
        if (normalized.equals(current.events())) return current;
        String updated = eventList(normalized);
        jdbc.update("""
            UPDATE operational_email_settings
            SET event_types=COALESCE(string_to_array(NULLIF(?,''), ','), '{}'::text[]), revision=revision+1
            WHERE tenant_id=?
            """, updated, tenant);
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (?,?,'settings.operational_email.updated','operating_settings',?,
                jsonb_build_object('previousEvents',string_to_array(?,','),'events',string_to_array(?,',')))
            """, tenant, actor.id(), tenant.toString(), eventList(current.events()), updated);
        return new Settings(relay.configured(), revision + 1, normalized);
    }

    private static String eventList(List<EventType> events) {
        return events.stream().map(Enum::name).collect(Collectors.joining(","));
    }

    Preferences preferences(CurrentUser user, UUID tenant) {
        String address = accountEmail(user, tenant);
        var granted = access.grantsFor(user, tenant).permissionKeys();
        boolean eligible = OperationalMailRelay.address(address) != null
            && granted.contains("control_tower.view") && granted.stream().anyMatch(OPERATIONAL_PERMISSIONS::contains);
        return jdbc.queryForObject("""
            SELECT COALESCE(p.enabled,false), COALESCE(p.locale, CASE WHEN t.default_locale='ar' THEN 'ar' ELSE 'en' END)
            FROM tenants t LEFT JOIN operational_email_preferences p ON p.tenant_id=t.id AND p.user_id=?
            WHERE t.id=?
            """, (rs, n) -> new Preferences(rs.getBoolean(1), rs.getString(2), eligible), user.id(), tenant);
    }

    @Transactional
    public Preferences configurePreferences(CurrentUser user, UUID tenant, boolean enabled, String locale) {
        Preferences current = preferences(user, tenant);
        if (enabled && !current.canReceive()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An active email address and operational access are required");
        }
        jdbc.update("""
            INSERT INTO operational_email_preferences(tenant_id,user_id,enabled,locale) VALUES (?,?,?,?)
            ON CONFLICT(tenant_id,user_id) DO UPDATE SET enabled=excluded.enabled,locale=excluded.locale
            """, tenant, user.id(), enabled, locale);
        return new Preferences(enabled, locale, current.canReceive());
    }

    void test(CurrentUser user, UUID tenant) {
        features.requireEnabled(tenant, OPERATIONAL_EMAIL_ALERTS);
        String address = accountEmail(user, tenant);
        if (!relay.configured() || OperationalMailRelay.address(address) == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Configure the email relay and add your account email first");
        }
        boolean ar = preferences(user, tenant).locale().equals("ar");
        try {
            relay.send(address, ar ? "tmsOne.ai | اختبار تنبيهات العمليات" : "tmsOne.ai | Operational email test",
                ar ? "هذه رسالة اختبار لتنبيهات العمليات في tmsOne.ai."
                    : "This is a test of tmsOne.ai operational email alerts.");
        } catch (MailException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The operational email relay did not accept the test");
        }
    }

    private String accountEmail(CurrentUser user, UUID tenant) {
        return jdbc.query("SELECT u.email FROM app_users u WHERE u.id=? AND u.auth_revision=? " + ACTIVE_INTERNAL_ACCOUNT,
            rs -> {
                if (!rs.next()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Internal organisation access is required");
                return rs.getString(1);
            }, user.id(), user.authRevision(), tenant);
    }

    @Scheduled(fixedDelayString="${tmsone.operational-email.interval-ms:60000}", initialDelay=15_000)
    public void sendDueAlerts() {
        if (!relay.configured()) return;
        var branches = jdbc.query("""
            SELECT b.tenant_id,b.id,b.code,b.timezone,t.currency
            FROM branches b JOIN tenants t ON t.id=b.tenant_id
            WHERE b.active AND t.status='ACTIVE'
            ORDER BY b.tenant_id,b.id
            """, (rs, n) -> new Branch(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                ZoneId.of(rs.getString(4)), rs.getString(5).strip()));
        for (Branch branch : branches) {
            try (var scope = DatabaseScope.bind(new DatabaseScope.Branch(branch.tenant(), branch.id()))) {
                process(branch);
            } catch (RuntimeException error) {
                LOG.warn("Could not process operational email alerts for branch {}", branch.id());
            }
        }
    }

    private void process(Branch branch) {
        if (!features.enabled(branch.tenant(), OPERATIONAL_EMAIL_ALERTS)) return;
        var types = settings(branch.tenant()).events();
        if (types.isEmpty()) return;
        var recipients = recipients(branch.tenant(), null);
        if (recipients.isEmpty()) return;
        var eventKeys = types.stream().map(Enum::name).collect(Collectors.toUnmodifiableSet());
        for (Recipient recipient : recipients) {
            try {
                access.requireBranchPermission(recipient.user(), branch.tenant(), branch.id(), "control_tower.view");
                var permissions = Set.copyOf(access.grantsFor(recipient.user(), branch.tenant()).permissionKeys());
                var scope = new ControlTowerTypes.Scope(branch.tenant(), branch.id(), branch.timezone(),
                    branch.currency(), permissions, Instant.now());
                var visible = alerts.operationalEmailAlerts(scope, eventKeys, recipient.user().id());
                send(branch, recipient, visible);
            } catch (ResponseStatusException denied) {
                // Branch grants or membership can change between listing recipients and delivery.
                if (denied.getStatusCode().value() != 401 && denied.getStatusCode().value() != 403) throw denied;
            }
        }
    }

    private List<Recipient> recipients(UUID tenant, UUID userId) {
        return jdbc.query("""
            SELECT u.id,u.username,u.display_name,u.is_platform_admin,u.auth_revision,u.email,p.locale
            FROM operational_email_preferences p JOIN app_users u ON u.id=p.user_id
            WHERE p.tenant_id=? AND p.enabled AND u.email IS NOT NULL
              AND (CAST(? AS uuid) IS NULL OR u.id=?)
            """ + ACTIVE_INTERNAL_ACCOUNT + " ORDER BY u.id", (rs, n) ->
                new Recipient(new CurrentUser(rs.getObject(1, UUID.class),rs.getString(2),rs.getString(3),null,
                    rs.getBoolean(4),"ACTIVE",rs.getLong(5)),rs.getString(6),rs.getString(7)), tenant,userId,userId,tenant)
            .stream().filter(recipient -> OperationalMailRelay.address(recipient.email()) != null).toList();
    }

    private void send(Branch branch, Recipient recipient, List<ControlTowerTypes.Alert> visible) {
        if (visible.isEmpty() || !features.enabled(branch.tenant(), OPERATIONAL_EMAIL_ALERTS)) return;
        UUID token = UUID.randomUUID();
        var claimed = new ArrayList<ControlTowerTypes.Alert>();
        for (var alert : visible) {
            int updated = jdbc.update("""
                INSERT INTO operational_email_deliveries(tenant_id,branch_id,recipient_user_id,event_type,entity_id,
                    event_version,claim_token,attempts,next_attempt_at)
                VALUES (?,?,?,?,?,COALESCE(to_char(CAST(? AS timestamp),'YYYY-MM-DD"T"HH24:MI:SS.US'),''),?,
                    1, now() + interval '5 minutes')
                ON CONFLICT (tenant_id,branch_id,recipient_user_id,event_type,entity_id,event_version)
                DO UPDATE SET claim_token=excluded.claim_token,
                    attempts=operational_email_deliveries.attempts + 1,
                    next_attempt_at=now() + make_interval(mins => least(60, 5 * operational_email_deliveries.attempts))
                WHERE operational_email_deliveries.sent_at IS NULL AND operational_email_deliveries.next_attempt_at <= now()
                    AND operational_email_deliveries.attempts < 8
                """, branch.tenant(), branch.id(), recipient.user().id(), alert.kind(), alert.entityId(), alert.happenedAt(), token);
            if (updated > 0) claimed.add(alert);
        }
        if (claimed.isEmpty()) return;
        var current = recipients(branch.tenant(), recipient.user().id());
        if (current.isEmpty() || !features.enabled(branch.tenant(), OPERATIONAL_EMAIL_ALERTS)) return;
        var receiver = current.getFirst();
        access.requireBranchPermission(receiver.user(), branch.tenant(), branch.id(), "control_tower.view");
        var permissions = access.grantsFor(receiver.user(), branch.tenant()).permissionKeys();
        var selectedTypes = settings(branch.tenant()).events();
        if (claimed.stream().map(alert -> EventType.valueOf(alert.kind()))
                .anyMatch(type -> !permissions.contains(type.permission) || !selectedTypes.contains(type))) return;

        boolean ar = receiver.locale().equals("ar");
        String title = ar ? "تنبيهات العمليات" : "Operational alerts";
        StringBuilder body = new StringBuilder(title).append(" · ").append(branch.code()).append("\n\n");
        for (var alert : claimed) {
            body.append(EventType.valueOf(alert.kind()).label(ar)).append(" · ").append(alert.reference()).append('\n');
        }
        try {
            relay.send(receiver.email(), "tmsOne.ai | " + title + " · " + branch.code(), body.toString());
        } catch (MailException unavailable) {
            LOG.warn("Operational email relay did not accept an alert for branch {}", branch.id());
            return;
        }
        jdbc.update("""
            UPDATE operational_email_deliveries SET sent_at=now()
            WHERE tenant_id=? AND branch_id=? AND recipient_user_id=? AND claim_token=?
            """, branch.tenant(), branch.id(), recipient.user().id(), token);
    }
}
