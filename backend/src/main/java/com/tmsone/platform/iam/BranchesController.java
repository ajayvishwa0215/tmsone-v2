package com.tmsone.platform.iam;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}")
public class BranchesController {
    private static final String DEFAULT_BRANCH_CHANGED = "iam.tenant_default_branch.updated";
    private static final String ASSIGNMENT_SELECT = """
        SELECT m.id, u.username, u.display_name, m.status,
               u.is_platform_admin OR EXISTS (
                   SELECT 1 FROM membership_roles mr
                   JOIN roles r ON r.tenant_id = mr.tenant_id AND r.id = mr.role_id
                   WHERE mr.tenant_id = m.tenant_id AND mr.membership_id = m.id
                     AND r.code IN ('TENANT_ADMIN', 'SUPERADMIN') AND r.system_template AND r.locked_template
               ) AS all_branches,
               ARRAY(
                   SELECT g.branch_id::text
                   FROM membership_branch_grants g
                   JOIN branches b ON b.tenant_id = g.tenant_id AND b.id = g.branch_id AND b.active
                   WHERE g.tenant_id = m.tenant_id AND g.membership_id = m.id
                   ORDER BY b.code
               ) AS branch_ids,
               (SELECT b.id FROM branches b WHERE b.tenant_id = m.tenant_id
                 AND b.id = m.default_branch_id AND b.active) AS default_branch_id
        FROM tenant_memberships m
        JOIN app_users u ON u.id = m.user_id
        WHERE m.tenant_id = ? AND m.status <> 'REMOVED'
        """;

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;
    private final TenantAccess access;
    private final IamRecordHistory history;

    public BranchesController(JdbcTemplate jdbc, TenantAccess access, IamRecordHistory history) {
        this.jdbc = jdbc;
        this.namedJdbc = new NamedParameterJdbcTemplate(jdbc);
        this.access = access;
        this.history = history;
    }

    @GetMapping("/branches")
    public List<TenantAccess.Branch> listBranches(@AuthenticationPrincipal CurrentUser actor,
                                                  @PathVariable UUID tenantId) {
        return access.branchesFor(actor, tenantId);
    }

    @GetMapping("/branches/default")
    public DefaultBranch getDefaultBranch(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId) {
        access.requirePermission(actor, tenantId, "iam.view");
        UUID branchId = jdbc.queryForObject("""
            SELECT default_branch_id FROM tenants WHERE id = ?
            """, UUID.class, tenantId);
        return new DefaultBranch(branchId);
    }

    @PutMapping("/branches/default")
    @Transactional
    public DefaultBranch setDefaultBranch(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
                                          @RequestBody DefaultBranch request) {
        access.requireIamManager(actor, tenantId);
        UUID previous = jdbc.queryForObject("""
            SELECT default_branch_id FROM tenants WHERE id = ? FOR UPDATE
            """, UUID.class, tenantId);
        UUID branchId = request.defaultBranchId();
        if (branchId != null) {
            access.requireBranchAccess(actor, tenantId, branchId);
        }
        if (Objects.equals(previous, branchId)) return request;

        String before = history.snapshot(IamRecordHistory.Kind.TENANT, tenantId, tenantId);
        jdbc.update("UPDATE tenants SET default_branch_id = ? WHERE id = ?", branchId, tenantId);
        UUID activityId = jdbc.queryForObject("""
            INSERT INTO audit_events (tenant_id, actor_user_id, event_key, entity_type, entity_id, detail)
            VALUES (?, ?, ?, 'tenant', ?, jsonb_build_object(
                'previousDefaultBranchId', CAST(? AS uuid), 'defaultBranchId', CAST(? AS uuid)))
            RETURNING id
            """, UUID.class, tenantId, actor.id(), DEFAULT_BRANCH_CHANGED, tenantId.toString(), previous, branchId);
        history.capture(actor, IamRecordHistory.Kind.TENANT, tenantId, tenantId, DEFAULT_BRANCH_CHANGED, activityId, before);
        return request;
    }

    @PostMapping("/branches")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public TenantAccess.Branch createBranch(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
                                            @Valid @RequestBody CreateBranch request) {
        access.requireIamManager(actor, tenantId);
        String timezone = optionalText(request.timezone());
        if (timezone == null) {
            timezone = jdbc.queryForObject("SELECT timezone FROM tenants WHERE id = ?", String.class, tenantId);
        }
        validateTimezone(timezone);
        TenantAccess.Branch branch;
        try {
            branch = jdbc.queryForObject("""
                INSERT INTO branches (tenant_id, code, name, name_ar, emirate, timezone)
                VALUES (?, ?, ?, ?, ?, ?)
                RETURNING id, code, name, name_ar, emirate, timezone, date_format
                """, TenantAccess.BRANCH_ROW, tenantId, request.code().strip().toUpperCase(Locale.ROOT),
                request.name().strip(), optionalText(request.nameAr()), optionalText(request.emirate()), timezone);
        } catch (DuplicateKeyException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A branch with this code already exists.");
        }
        UUID activityId = jdbc.queryForObject("""
            INSERT INTO audit_events (tenant_id, actor_user_id, event_key, entity_type, entity_id)
            VALUES (?, ?, 'iam.branch.created', 'branch', ?) RETURNING id
            """, UUID.class, tenantId, actor.id(), branch.id().toString());
        history.capture(actor, IamRecordHistory.Kind.BRANCH, tenantId, branch.id(), "iam.branch.created", activityId, null);
        return branch;
    }

    @PutMapping("/branches/{branchId}")
    @Transactional
    public TenantAccess.Branch updateBranch(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
                                            @PathVariable UUID branchId, @Valid @RequestBody UpdateBranch request) {
        access.requireIamManager(actor, tenantId);
        // Tenant edits also lock the parent before the branch. Take the audit foreign-key lock in that order.
        if (jdbc.queryForList("SELECT id FROM tenants WHERE id = ? AND status = 'ACTIVE' FOR SHARE",
                UUID.class, tenantId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Tenant not found.");
        }
        List<TenantAccess.Branch> matches = jdbc.query("""
            SELECT id, code, name, name_ar, emirate, timezone, date_format
            FROM branches WHERE tenant_id = ? AND id = ? AND active
            FOR UPDATE
            """, TenantAccess.BRANCH_ROW, tenantId, branchId);
        if (matches.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Branch not found.");
        }
        TenantAccess.Branch previous = matches.getFirst();
        String timezone = optionalText(request.timezone());
        if (timezone == null) timezone = previous.timezone();
        else if (!timezone.equals(previous.timezone())) validateTimezone(timezone);
        var updated = new TenantAccess.Branch(branchId, previous.code(), request.name().strip(),
            optionalText(request.nameAr()), optionalText(request.emirate()), timezone, previous.dateFormat());
        if (previous.equals(updated)) return previous;

        String before = history.snapshot(IamRecordHistory.Kind.BRANCH, tenantId, branchId);
        jdbc.update("""
            UPDATE branches SET name = ?, name_ar = ?, emirate = ?, timezone = ? WHERE tenant_id = ? AND id = ?
            """, updated.name(), updated.nameAr(), updated.emirate(), updated.timezone(), tenantId, branchId);
        history.captureBranchUpdate(actor, tenantId, branchId, before);
        return updated;
    }

    @GetMapping("/iam/branch-assignments")
    public List<BranchAssignment> listAssignments(@AuthenticationPrincipal CurrentUser actor,
                                                   @PathVariable UUID tenantId) {
        access.requirePermission(actor, tenantId, "iam.view");
        return jdbc.query(ASSIGNMENT_SELECT + " ORDER BY lower(u.display_name), u.username", (rs, row) -> assignment(rs), tenantId);
    }

    @PutMapping("/iam/branch-assignments/{membershipId}")
    @Transactional
    public BranchAssignment updateAssignment(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
                                              @PathVariable UUID membershipId, @Valid @RequestBody UpdateAssignment request) {
        access.requireIamManager(actor, tenantId);
        List<UUID> memberUsers = jdbc.query("""
            SELECT user_id FROM tenant_memberships
            WHERE tenant_id = ? AND id = ? AND status <> 'REMOVED'
            FOR UPDATE
            """, (rs, row) -> rs.getObject("user_id", UUID.class), tenantId, membershipId);
        if (memberUsers.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Tenant member was not found.");
        }
        if (memberUsers.getFirst().equals(actor.id())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You cannot edit your own branch assignment.");
        }
        if (findAssignment(tenantId, membershipId).allBranches()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Administrators have access to all active branches.");
        }
        validateAssignment(tenantId, request);

        String before = history.snapshot(IamRecordHistory.Kind.USER, tenantId, membershipId);
        jdbc.update("DELETE FROM membership_branch_grants WHERE tenant_id = ? AND membership_id = ?",
            tenantId, membershipId);
        if (!request.branchIds().isEmpty()) {
            jdbc.batchUpdate("""
                INSERT INTO membership_branch_grants (tenant_id, membership_id, branch_id) VALUES (?, ?, ?)
                """, request.branchIds().stream().map(branchId -> new Object[]{tenantId, membershipId, branchId}).toList());
        }
        jdbc.update("UPDATE tenant_memberships SET default_branch_id = ? WHERE tenant_id = ? AND id = ?",
            request.defaultBranchId(), tenantId, membershipId);
        auditAssignment(actor, tenantId, membershipId, request.defaultBranchId(), before);
        return findAssignment(tenantId, membershipId);
    }

    private void validateAssignment(UUID tenantId, UpdateAssignment request) {
        List<UUID> branchIds = request.branchIds();
        if (new HashSet<>(branchIds).size() != branchIds.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Each branch can be assigned only once.");
        }
        if (request.defaultBranchId() != null && !branchIds.contains(request.defaultBranchId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The default branch must be one of the assigned branches.");
        }
        if (!branchIds.isEmpty()) {
            Long matched = namedJdbc.queryForObject("""
                SELECT count(*) FROM branches
                WHERE tenant_id = :tenantId AND active AND id IN (:branchIds)
                """, Map.of("tenantId", tenantId, "branchIds", branchIds), Long.class);
            if (matched == null || matched != branchIds.size()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Every selected branch must be active in this tenant.");
            }
        }
    }

    private BranchAssignment findAssignment(UUID tenantId, UUID membershipId) {
        return jdbc.queryForObject(ASSIGNMENT_SELECT + " AND m.id = ?", (rs, row) -> assignment(rs), tenantId, membershipId);
    }

    private static BranchAssignment assignment(ResultSet rs) throws SQLException {
        var branchArray = rs.getArray("branch_ids");
        try {
            List<UUID> branches = Arrays.stream((String[]) branchArray.getArray()).map(UUID::fromString).toList();
            return new BranchAssignment(rs.getObject("id", UUID.class), rs.getString("username"),
                rs.getString("display_name"), rs.getString("status"), rs.getBoolean("all_branches"),
                branches, rs.getObject("default_branch_id", UUID.class));
        } finally {
            branchArray.free();
        }
    }

    private void auditAssignment(CurrentUser actor, UUID tenantId, UUID membershipId, UUID defaultBranchId, String before) {
        UUID activityId = jdbc.queryForObject("""
            INSERT INTO audit_events (tenant_id, actor_user_id, event_key, entity_type, entity_id, detail)
            VALUES (?, ?, 'iam.branch_assignment.updated', 'tenant_membership', ?,
                jsonb_build_object('defaultBranchId', CAST(? AS uuid), 'branchIds',
                    COALESCE((SELECT jsonb_agg(g.branch_id ORDER BY g.branch_id) FROM membership_branch_grants g
                              WHERE g.tenant_id = ? AND g.membership_id = ?), '[]'::jsonb)))
            RETURNING id
            """, UUID.class, tenantId, actor.id(), membershipId.toString(), defaultBranchId, tenantId, membershipId);
        history.capture(actor, IamRecordHistory.Kind.USER, tenantId, membershipId,
            "iam.branch_assignment.updated", activityId, before);
    }

    private static String optionalText(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static void validateTimezone(String timezone) {
        if (!ZoneId.getAvailableZoneIds().contains(timezone)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select a valid IANA time zone.");
        }
    }

    public record CreateBranch(@NotBlank @Size(max = 40) @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9_-]*") String code,
                               @NotBlank @Size(max = 180) String name, @Size(max = 180) String nameAr,
                               @Size(max = 80) String emirate, @Size(max = 80) String timezone) { }

    public record UpdateBranch(@NotBlank @Size(max = 180) String name, @Size(max = 180) String nameAr,
                               @Size(max = 80) String emirate, @Size(max = 80) String timezone) { }

    public record UpdateAssignment(@NotNull @Size(max = 500) List<@NotNull UUID> branchIds, UUID defaultBranchId) { }

    public record DefaultBranch(UUID defaultBranchId) { }

    public record BranchAssignment(UUID membershipId, String username, String displayName, String status,
                                   boolean allBranches, List<UUID> branchIds, UUID defaultBranchId) { }
}
