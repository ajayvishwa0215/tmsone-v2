package com.tmsone.platform.iam;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/tenants")
public class TenantsController {
    // The two tenants seeded together in V1 have the same transaction timestamp.
    static final String CREATION_ORDER = """
        ORDER BY t.created_at, CASE t.code WHEN 'GULF-TRANS' THEN 0 WHEN 'DESERT-LINE' THEN 1 ELSE 2 END, t.id
        """;
    private static final String TENANT_UPDATED = "tenant.updated";
    private static final String INITIAL_BRANCH_ORDER = "ORDER BY created_at, code, id LIMIT 1";
    private static final String SUMMARY_QUERY = """
        SELECT t.id, t.code, t.name, t.name_ar, t.country_code, t.group_id, COALESCE(g.name, '') AS group_name, t.status,
               COALESCE(b.emirate, '') AS emirate, t.timezone, t.currency, t.tax_rate, t.default_locale,
               t.concurrent_user_limit, initial.id AS branch_id, initial.code AS branch_code,
               initial.name AS branch_name, initial.emirate AS branch_region
        FROM tenants t LEFT JOIN tenant_groups g ON g.id = t.group_id
        LEFT JOIN LATERAL (SELECT emirate FROM branches WHERE tenant_id=t.id AND active ORDER BY code LIMIT 1) b ON true
        LEFT JOIN LATERAL (
            SELECT id, code, name, emirate FROM branches WHERE tenant_id=t.id %s
        ) initial ON true
        """.formatted(INITIAL_BRANCH_ORDER);

    private final JdbcTemplate jdbc;
    private final TenantAccess access;
    private final TenantRoleTemplates templates;
    private final IamRecordHistory history;
    private final ActiveAccountSessions sessions;

    public TenantsController(JdbcTemplate jdbc, TenantAccess access, TenantRoleTemplates templates, IamRecordHistory history,
            ActiveAccountSessions sessions) {
        this.jdbc = jdbc;
        this.access = access;
        this.templates = templates;
        this.history = history;
        this.sessions = sessions;
    }

    @GetMapping
    public List<Map<String, Object>> list(@AuthenticationPrincipal CurrentUser user) {
        boolean platformAdmin = access.isPlatformAdmin(user);
        return jdbc.query(SUMMARY_QUERY + """
            WHERE (? = true OR (t.status = 'ACTIVE' AND EXISTS (SELECT 1 FROM tenant_memberships m WHERE m.tenant_id=t.id AND m.user_id=? AND m.status='ACTIVE')))
            """ + CREATION_ORDER, (rs, row) -> summary(rs, platformAdmin), platformAdmin, user.id());
    }

    @PostMapping
    @Transactional
    public Map<String, Object> create(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody CreateTenant request) {
        requirePlatformAdmin(user);
        String code = request.code().strip().toUpperCase(Locale.ROOT);
        Integer limit = userLimit(request.concurrentUserLimit());
        UUID groupId = request.groupId() == null ? resolveLegacyGroup(request.group()) : requireGroup(request.groupId());
        UUID tenantId;
        try {
            tenantId = jdbc.queryForObject("""
                INSERT INTO tenants (code,name,name_ar,country_code,timezone,currency,default_locale,tax_rate,group_id,concurrent_user_limit)
                VALUES (?,?,?,?,?,?,?,?,?,?) RETURNING id
                """, UUID.class, code, request.name().strip(), optionalText(request.nameAr()), request.countryCode(),
                request.timezone(), request.currency(), request.defaultLocale(), request.taxRate(), groupId, limit);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tenant code already exists");
        }
        jdbc.update("INSERT INTO tenant_auth_policies (tenant_id) VALUES (?)", tenantId);
        templates.seed(tenantId);
        String branchCode = request.initialBranchCode() == null ? "MAIN"
            : request.initialBranchCode().toUpperCase(Locale.ROOT);
        String branchName = request.initialBranchName() == null || request.initialBranchName().isBlank()
            ? request.emirate().strip() + " Operations" : request.initialBranchName().strip();
        String branchNameAr = request.initialBranchNameAr() == null ? optionalText(request.nameAr())
            : optionalText(request.initialBranchNameAr());
        UUID branchId = jdbc.queryForObject("""
            INSERT INTO branches (tenant_id,code,name,name_ar,emirate,timezone) VALUES (?,?,?,?,?,?) RETURNING id
            """, UUID.class, tenantId, branchCode, branchName, branchNameAr, request.emirate().strip(), request.timezone());
        UUID activityId = jdbc.queryForObject("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (?,?,'tenant.created','tenant',?,jsonb_build_object('name',CAST(? AS text),
                'concurrentUserLimit',CAST(? AS integer))) RETURNING id
            """, UUID.class, tenantId, user.id(), tenantId.toString(), request.name().strip(), limit);
        history.capture(user, IamRecordHistory.Kind.TENANT, tenantId, tenantId, "tenant.created", activityId, null);
        history.capture(user, IamRecordHistory.Kind.BRANCH, tenantId, branchId, "iam.branch.created", null, null);
        history.capture(user, IamRecordHistory.Kind.AUTH_POLICY, tenantId, tenantId,
            "iam.authentication_policy.created", null, null);
        return summary(tenantId);
    }

    @PutMapping("/{tenantId}")
    @Transactional
    public Map<String, Object> update(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @Valid @RequestBody UpdateTenant request) {
        requirePlatformAdmin(user);
        TenantDetails previous = jdbc.query("""
            SELECT name, name_ar, group_id, country_code, concurrent_user_limit FROM tenants WHERE id = ? FOR UPDATE
            """, rs -> rs.next() ? new TenantDetails(rs.getString("name"), rs.getString("name_ar"),
                rs.getObject("group_id", UUID.class), rs.getString("country_code"), rs.getObject("concurrent_user_limit", Integer.class))
                : null, tenantId);
        if (previous == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Tenant not found");

        TenantEdit details = request.details();
        TenantDetails next = new TenantDetails(request.name().strip(),
            details == null ? previous.nameAr() : optionalText(details.nameAr()),
            details == null ? previous.groupId() : requireGroup(details.groupId()),
            details == null ? previous.countryCode() : details.countryCode(), userLimit(request.concurrentUserLimit()));
        InitialBranchEdit branchEdit = details == null ? null : details.initialBranch();
        InitialBranch branch = branchEdit == null ? null : lockInitialBranch(tenantId, branchEdit.id());
        boolean branchChanged = branch != null && (!branch.name().equals(branchEdit.name().strip())
            || !Objects.equals(branch.region(), optionalText(branchEdit.region())));
        if (previous.equals(next) && !branchChanged) return summary(tenantId);

        String before = history.snapshot(IamRecordHistory.Kind.TENANT, tenantId, tenantId);
        if (!previous.equals(next)) {
            jdbc.update("""
                UPDATE tenants SET name = ?, name_ar = ?, group_id = ?, country_code = ?, concurrent_user_limit = ?, updated_at = now()
                WHERE id = ?
                """, next.name(), next.nameAr(), next.groupId(), next.countryCode(), next.concurrentUserLimit(), tenantId);
        }
        if (branchChanged) updateInitialBranch(user, tenantId, branch, branchEdit);
        UUID activityId = jdbc.queryForObject("""
            INSERT INTO audit_events (tenant_id, actor_user_id, event_key, entity_type, entity_id, detail)
            VALUES (?, ?, ?, 'tenant', ?, jsonb_build_object(
                'before', jsonb_build_object('name', CAST(? AS text), 'concurrentUserLimit', CAST(? AS integer),
                    'nameAr', CAST(? AS text), 'groupId', CAST(? AS uuid), 'countryCode', CAST(? AS text)),
                'after', jsonb_build_object('name', CAST(? AS text), 'concurrentUserLimit', CAST(? AS integer),
                    'nameAr', CAST(? AS text), 'groupId', CAST(? AS uuid), 'countryCode', CAST(? AS text))))
            RETURNING id
            """, UUID.class, tenantId, user.id(), TENANT_UPDATED, tenantId.toString(), previous.name(),
                previous.concurrentUserLimit(), previous.nameAr(), previous.groupId(), previous.countryCode(),
                next.name(), next.concurrentUserLimit(), next.nameAr(), next.groupId(), next.countryCode());
        history.capture(user, IamRecordHistory.Kind.TENANT, tenantId, tenantId, TENANT_UPDATED, activityId, before);
        return summary(tenantId);
    }

    private UUID resolveLegacyGroup(String value) {
        String name = optionalText(value);
        if (name == null) return null;
        // Serialize name lookups with the Group master so concurrent requests cannot recreate the same name.
        jdbc.execute("LOCK TABLE tenant_groups IN SHARE ROW EXCLUSIVE MODE");
        List<UUID> existing = jdbc.query("""
            SELECT id FROM tenant_groups WHERE lower(btrim(name)) = lower(?) ORDER BY code
            """, (rs, row) -> rs.getObject(1, UUID.class), name);
        if (!existing.isEmpty()) return existing.getFirst();
        String prefix = name.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "-").replaceAll("(^-|-$)", "");
        if (prefix.length() > 26) prefix = prefix.substring(0, 26);
        String code = (prefix.isBlank() ? "GROUP" : prefix) + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        return jdbc.queryForObject("INSERT INTO tenant_groups(code, name) VALUES (?, ?) RETURNING id", UUID.class, code, name);
    }

    private UUID requireGroup(UUID groupId) {
        if (groupId != null && !Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM tenant_groups WHERE id = ?)", Boolean.class, groupId))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select an existing tenant group");
        }
        return groupId;
    }

    private InitialBranch lockInitialBranch(UUID tenantId, UUID branchId) {
        InitialBranch branch = jdbc.query("""
            SELECT id, code, name, emirate FROM branches WHERE tenant_id = ?
            """ + INITIAL_BRANCH_ORDER + " FOR UPDATE", rs -> rs.next()
                ? new InitialBranch(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"), rs.getString("emirate"))
                : null, tenantId);
        if (branch == null || !branch.id().equals(branchId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Reload the tenant and edit its first branch");
        }
        return branch;
    }

    private void updateInitialBranch(CurrentUser user, UUID tenantId, InitialBranch branch, InitialBranchEdit edit) {
        String before = history.snapshot(IamRecordHistory.Kind.BRANCH, tenantId, branch.id());
        String name = edit.name().strip();
        String region = optionalText(edit.region());
        jdbc.update("UPDATE branches SET name = ?, emirate = ? WHERE tenant_id = ? AND id = ?",
            name, region, tenantId, branch.id());
        history.captureBranchUpdate(user, tenantId, branch.id(), before);
    }

    private static String optionalText(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private void requirePlatformAdmin(CurrentUser user) {
        if (!access.isPlatformAdmin(user)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Platform administrator access required");
        }
    }

    private static Integer userLimit(BigDecimal value) {
        return value == null ? null : value.intValueExact();
    }

    private Map<String, Object> summary(UUID tenantId) {
        return jdbc.queryForObject(SUMMARY_QUERY + "WHERE t.id = ?", (rs, row) -> summary(rs, true), tenantId);
    }

    private static Map<String, Object> summary(ResultSet rs, boolean platformAdmin) throws SQLException {
        Map<String, Object> tenant = new HashMap<>(Map.of("id", rs.getObject("id", UUID.class).toString(),
            "code", rs.getString("code"), "name", rs.getString("name"), "group", rs.getString("group_name"),
            "status", rs.getString("status"), "emirate", rs.getString("emirate"), "timezone", rs.getString("timezone"),
            "currency", rs.getString("currency"), "taxRate", rs.getBigDecimal("tax_rate"),
            "locale", rs.getString("default_locale")));
        tenant.put("countryCode", rs.getString("country_code"));
        tenant.put("nameAr", rs.getString("name_ar"));
        if (platformAdmin) {
            tenant.put("concurrentUserLimit", rs.getObject("concurrent_user_limit", Integer.class));
            tenant.put("groupId", rs.getObject("group_id", UUID.class));
            UUID branchId = rs.getObject("branch_id", UUID.class);
            tenant.put("initialBranch", branchId == null ? null : new InitialBranch(branchId,
                rs.getString("branch_code"), rs.getString("branch_name"), rs.getString("branch_region")));
        }
        return tenant;
    }

    @PostMapping("/{tenantId}/select")
    @Transactional
    public Map<String, Object> select(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, HttpSession session) {
        TenantAccess.Grants grants = access.grantsFor(user, tenantId);
        List<TenantAccess.Branch> branches = access.branchesFor(user, tenantId);
        String activeBranchId = branches.isEmpty() ? "" : branches.getFirst().id().toString();
        sessions.selectTenant(user, session, tenantId);
        jdbc.update("INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id) VALUES (?,?,?,?,?)",
            tenantId, user.id(), "tenant.context.selected", "tenant", tenantId.toString());
        jdbc.update("""
            INSERT INTO user_workspace_preferences(user_id,last_tenant_id) VALUES (?,?)
            ON CONFLICT (user_id) DO UPDATE SET last_tenant_id=EXCLUDED.last_tenant_id
            """,user.id(),tenantId);
        session.setAttribute(AuthController.TENANT_SESSION_KEY, tenantId.toString());
        session.setAttribute(AuthController.BRANCH_SESSION_KEY, activeBranchId);
        return Map.of("activeTenantId", tenantId.toString(), "permissions", grants.permissionKeys(),
            "canManageIam", grants.canManageIam(), "branches", branches, "activeBranchId", activeBranchId);
    }

    @PostMapping("/{tenantId}/branches/{branchId}/select")
    public Map<String, String> selectBranch(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, HttpSession session) {
        access.requireBranchAccess(user, tenantId, branchId);
        if (!tenantId.toString().equals(session.getAttribute(AuthController.TENANT_SESSION_KEY))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Select this tenant before switching its branch");
        }
        session.setAttribute(AuthController.BRANCH_SESSION_KEY, branchId.toString());
        return Map.of("activeBranchId", branchId.toString());
    }

    public record CreateTenant(
        @NotBlank @Size(max=40) @Pattern(regexp="[A-Za-z0-9][A-Za-z0-9_-]*") String code,
        @NotBlank @Size(max=180) String name,
        @Size(max=180) String nameAr,
        @Size(max=180) String group,
        UUID groupId,
        @NotBlank @Pattern(regexp="AE|MA|IN|KE") String countryCode,
        @NotBlank @Size(max=80) String timezone,
        @NotBlank @Pattern(regexp="AED|USD|SAR|OMR|BHD|QAR|KWD|MAD|INR|KES") String currency,
        @NotBlank @Pattern(regexp="en|ar|fr") String defaultLocale,
        @NotNull @DecimalMin("0.0") @DecimalMax("100.0") BigDecimal taxRate,
        @NotBlank @Size(max=80) String emirate,
        @Positive @DecimalMax("2147483647") @Digits(integer=10,fraction=0) BigDecimal concurrentUserLimit,
        @Size(max=40) @Pattern(regexp="[A-Za-z0-9][A-Za-z0-9_-]*") String initialBranchCode,
        @Size(max=180) String initialBranchName,
        @Size(max=180) String initialBranchNameAr
    ) { }

    public record UpdateTenant(
        @NotBlank @Size(max=180) String name,
        @JsonProperty(required=true) @Positive @DecimalMax("2147483647") @Digits(integer=10,fraction=0)
        BigDecimal concurrentUserLimit,
        @Valid TenantEdit details
    ) { }

    public record TenantEdit(
        @Size(max=180) String nameAr,
        UUID groupId,
        @NotBlank @Pattern(regexp="AE|SA|OM|BH|QA|KW|MA|IN|KE") String countryCode,
        @Valid InitialBranchEdit initialBranch
    ) { }

    public record InitialBranchEdit(@NotNull UUID id, @NotBlank @Size(max=180) String name, @Size(max=80) String region) { }

    private record InitialBranch(UUID id, String code, String name, String region) { }
    private record TenantDetails(String name, String nameAr, UUID groupId, String countryCode, Integer concurrentUserLimit) { }
}
