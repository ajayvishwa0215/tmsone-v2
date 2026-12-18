package com.tmsone.platform.audit;

import com.tmsone.platform.iam.CurrentUser;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class AuditRecordLinks {
    private static final Set<String> TENANT_KINDS = Set.of("USER", "ROLE", "BRANCH", "TENANT", "AUTH_POLICY");
    private static final Set<String> RESOURCES = Set.of("VEHICLE", "TRAILER", "DRIVER");

    static final Map<String, NativeRecord> BRANCH_TARGETS = Map.ofEntries(
        Map.entry("ORDER", new NativeRecord("transport_orders", "reference", "Orders")),
        Map.entry("LOAD", new NativeRecord("transport_loads", "reference", "Loads & Planning")),
        Map.entry("TRIP", new NativeRecord("transport_trips", "reference", "Dispatch & Trips")),
        Map.entry("INVOICE", new NativeRecord("commercial_invoices", "reference", "Customer Billing")),
        Map.entry("SETTLEMENT", new NativeRecord("commercial_settlements", "reference", "Driver & Carrier Settlements")),
        Map.entry("COMPLIANCE", new NativeRecord("fleet_compliance_records", "reference", "Compliance & Safety"))
    );

    private final JdbcTemplate jdbc;
    private final RecordHistoryAccess access;

    AuditRecordLinks(JdbcTemplate jdbc, RecordHistoryAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    // The audit register has already authorized the tenant and selected branch. Its rows are
    // server-generated, but the corresponding record can still have a stricter read policy.
    RelatedRecord related(CurrentUser user, UUID tenant, UUID branch, Set<String> permissions, String kind,
            String entityType, String reference, String event, String legacyKind) {
        if (reference == null) return null;
        boolean canViewHistory = permissions.contains("audit.history");
        boolean captured = kind != null;
        if (kind == null) {
            kind = legacyRecordKind(entityType, event, legacyKind);
            if (kind == null) return null;
        } else if ("SETTINGS".equals(kind) && event != null) {
            if (event.startsWith("MAPS.")) kind = "MAP_SETTINGS";
            if (event.startsWith("COMPLIANCE.")) kind = "COMPLIANCE_RULES";
        }
        UUID id = "COST_POLICY".equals(kind) ? branch : uuid(reference);
        if (id == null) return null;
        if ("RESOURCE".equals(kind)) {
            if (!permissions.contains("fleet.view")) return null;
            kind = resourceKind(tenant, branch, id);
            if (kind == null) return null;
        }
        if (TENANT_KINDS.contains(kind)) {
            if (!captured && !tenantHistoryEvent(kind, event)) return null;
            return tenantRecord(tenant, branch, permissions, kind, id, entityType, canViewHistory);
        }
        try {
            RecordHistory.Kind history = RecordHistory.kind(kind);
            if (!permissions.contains(history.permission())) return null;
            access.requireAdditional(user, tenant, branch, kind, id);
            return branchRecord(tenant, branch, kind, id, canViewHistory && (captured || history.legacyTypes().contains(entityType)));
        } catch (ResponseStatusException denied) {
            if (Set.of(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND).contains(denied.getStatusCode())) return null;
            throw denied;
        }
    }

    private RelatedRecord tenantRecord(UUID tenant, UUID branch, Set<String> permissions, String kind, UUID id,
            String entityType, boolean canViewHistory) {
        if (!permissions.contains("iam.view") && !("TENANT".equals(kind) && permissions.contains("settings.view")))
            return null;
        if ("BRANCH".equals(kind) && !branch.equals(id)) return null;
        if (Set.of("TENANT", "AUTH_POLICY").contains(kind) && !tenant.equals(id)) return null;

        if ("USER".equals(kind) && "user".equals(entityType)) {
            id = jdbc.query("SELECT id FROM tenant_memberships WHERE tenant_id=? AND user_id=?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, tenant, id);
            if (id == null) return null;
        }
        String title = switch (kind) {
            case "USER" -> title("""
                SELECT u.display_name FROM tenant_memberships m JOIN app_users u ON u.id=m.user_id
                WHERE m.tenant_id=? AND m.id=?
                """, tenant, id);
            case "ROLE" -> title("SELECT name FROM roles WHERE tenant_id=? AND id=?", tenant, id);
            case "BRANCH" -> title("SELECT name FROM branches WHERE tenant_id=? AND id=? AND active", tenant, id);
            case "TENANT" -> title("SELECT name FROM tenants WHERE id=?", id);
            case "AUTH_POLICY" -> title("""
                SELECT t.name FROM tenant_auth_policies p JOIN tenants t ON t.id=p.tenant_id
                WHERE p.tenant_id=?
                """, id);
            default -> null;
        };
        if (title == null) return null;
        String workspace = switch (kind) {
            case "USER" -> "Tenant Users";
            case "ROLE" -> "Roles & Permissions";
            default -> null;
        };
        return workspace != null || canViewHistory ? new RelatedRecord(kind, id, title, workspace, true) : null;
    }

    private RelatedRecord branchRecord(UUID tenant, UUID branch, String kind, UUID id, boolean hasHistory) {
        if (Set.of("SETTINGS", "MAP_SETTINGS", "COMPLIANCE_RULES", "COST_POLICY").contains(kind)) {
            if (!branch.equals(id) || !hasHistory) return null;
            String title = title("SELECT name FROM branches WHERE tenant_id=? AND id=?", tenant, id);
            return new RelatedRecord(kind, id, title, null, false);
        }
        if (RESOURCES.contains(kind)) {
            String code = title("""
                SELECT code FROM transport_resources WHERE tenant_id=? AND branch_id=? AND id=? AND kind=?
                """, tenant, branch, id, kind);
            if (code != null) return new RelatedRecord(kind, id, code,
                "DRIVER".equals(kind) ? "Drivers" : "Vehicles & Availability", false);
        }
        if ("DOCUMENT".equals(kind)) {
            String title = title("""
                SELECT title FROM digital_documents WHERE tenant_id=? AND branch_id=? AND id=? AND status='ACTIVE'
                """, tenant, branch, id);
            if (title != null) return new RelatedRecord(kind, id, title, "Document Center", false);
        }
        var target = BRANCH_TARGETS.get(kind);
        if (target != null) {
            // Identifiers come only from the native target catalog.
            String reference = title("SELECT %s FROM %s WHERE tenant_id=? AND branch_id=? AND id=?"
                .formatted(target.label(), target.table()), tenant, branch, id);
            if (reference != null) return new RelatedRecord(kind, id, reference, target.workspace(), false);
        }
        // A captured history remains readable for a retired record in the same scope.
        return hasHistory ? new RelatedRecord(kind, id, id.toString(), null, false) : null;
    }

    private String resourceKind(UUID tenant, UUID branch, UUID id) {
        return title("""
            SELECT coalesce(
                (SELECT kind FROM transport_resources WHERE tenant_id=? AND branch_id=? AND id=?),
                (SELECT record_kind FROM record_history WHERE tenant_id=? AND branch_id=? AND record_id=?
                    AND record_kind IN ('VEHICLE','TRAILER','DRIVER') ORDER BY occurred_at DESC LIMIT 1))
            """, tenant, branch, id, tenant, branch, id);
    }

    private String title(String sql, Object... args) {
        return jdbc.query(sql, rs -> rs.next() ? rs.getString(1) : null, args);
    }

    private static UUID uuid(String value) {
        if (value.length() != 36) return null;
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static boolean tenantHistoryEvent(String kind, String event) {
        if (event == null) return false;
        return switch (kind) {
            case "USER" -> Set.of("iam.member.created", "iam.member.updated", "iam.branch_assignment.updated",
                "iam.password_recovery.issued", "iam.password_recovery.completed", "iam.password.changed", "iam.member.email_updated").contains(event);
            case "ROLE" -> Set.of("iam.role.created", "iam.role.updated").contains(event);
            case "BRANCH" -> Set.of("iam.branch.created", "iam.branch.updated").contains(event);
            case "TENANT" -> Set.of("tenant.created", "operating.organization.updated").contains(event);
            case "AUTH_POLICY" -> "iam.authentication_policy.updated".equals(event);
            default -> false;
        };
    }

    private static String legacyRecordKind(String type, String event, String subtype) {
        if (type == null) return null;
        String action = event == null ? "" : event.toLowerCase(Locale.ROOT);
        return switch (type) {
            case "tenant_membership", "user" -> "USER";
            case "role" -> "ROLE";
            case "tenant" -> action.startsWith("iam.authentication_policy.") ? "AUTH_POLICY" : "TENANT";
            case "branch" -> action.startsWith("fleet.compliance.") ? "COMPLIANCE_RULES" : "BRANCH";
            case "operating_settings" -> action.startsWith("operating.organization.") ? "TENANT" : "SETTINGS";
            case "transport_resource", "resource" -> "RESOURCE";
            case "commercial_cost_rule" -> "commercial.allocation.changed".equals(action) ? "COST_POLICY" : null;
            // The original event points to the cost input, not the generated ledger record.
            case "fleet_cost_entry" -> null;
            case "document_intake" -> subtype == null ? null : "INTAKE_" + subtype;
            case "operations_agent_proposal" -> subtype == null ? null : "AGENT_" + subtype;
            default -> RecordHistory.uniqueLegacyKind(type);
        };
    }

    record NativeRecord(String table, String label, String workspace) { }
    record RelatedRecord(String kind, UUID id, String title, String workspace, boolean tenantScoped) { }
}
