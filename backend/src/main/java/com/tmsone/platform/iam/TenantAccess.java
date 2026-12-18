package com.tmsone.platform.iam;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TenantAccess {
    static final RowMapper<Branch> BRANCH_ROW = (rs, row) -> new Branch(
        rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
        rs.getString("name_ar"), rs.getString("emirate"), rs.getString("timezone"), rs.getString("date_format"));

    private final JdbcTemplate jdbc;

    public TenantAccess(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean isPlatformAdmin(CurrentUser user) {
        return jdbc.query("""
            SELECT is_platform_admin FROM app_users
            WHERE id = ? AND status = 'ACTIVE' AND auth_revision = ?
            """, rs -> {
                if (!rs.next()) {
                    throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "This account is no longer active");
                }
                return rs.getBoolean(1);
            }, user.id(), user.authRevision());
    }

    public Grants grantsFor(CurrentUser user, UUID tenantId) {
        return grantsFor(scopeFor(user, tenantId), tenantId);
    }

    private Scope scopeFor(CurrentUser user, UUID tenantId) {
        Scope scope = jdbc.query("""
            SELECT u.is_platform_admin, m.id AS membership_id, m.default_branch_id,
                t.default_branch_id AS tenant_default_branch_id, EXISTS (
                SELECT 1 FROM membership_roles mr
                JOIN roles r ON r.tenant_id = mr.tenant_id AND r.id = mr.role_id
                WHERE mr.tenant_id = t.id AND mr.membership_id = m.id
                  AND r.code IN ('TENANT_ADMIN', 'SUPERADMIN') AND r.system_template AND r.locked_template
            ) AS tenant_admin, partner.branch_id AS partner_branch, partner.status AS partner_status
            FROM app_users u
            JOIN tenants t ON t.id = ? AND t.status = 'ACTIVE'
            LEFT JOIN tenant_memberships m
              ON m.tenant_id = t.id AND m.user_id = u.id AND m.status = 'ACTIVE'
            LEFT JOIN LATERAL tmsone_partner_membership(m.tenant_id,m.id) partner ON true
            WHERE u.id = ? AND u.status = 'ACTIVE' AND u.auth_revision = ?
              AND (u.is_platform_admin OR m.id IS NOT NULL)
            """, rs -> rs.next() ? new Scope(rs.getBoolean("is_platform_admin"),
                rs.getObject("membership_id", UUID.class), rs.getObject("default_branch_id", UUID.class),
                rs.getObject("tenant_default_branch_id", UUID.class),
                rs.getBoolean("tenant_admin"),rs.getObject("partner_branch", UUID.class),
                "ACTIVE".equals(rs.getString("partner_status"))) : null, tenantId, user.id(), user.authRevision());
        if (scope == null) {
            isPlatformAdmin(user);
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have access to this tenant");
        }
        return scope;
    }

    private Grants grantsFor(Scope scope, UUID tenantId) {
        if (scope.platformAdmin()) {
            return new Grants(jdbc.queryForList("SELECT permission_key FROM permission_catalog ORDER BY permission_key", String.class), true);
        }
        if (scope.external()) {
            return new Grants(scope.partnerActive() ? List.of("digital.view") : List.of(), false);
        }
        List<String> keys = jdbc.queryForList("""
            SELECT DISTINCT rp.permission_key FROM membership_roles mr
            JOIN role_permissions rp ON rp.tenant_id = mr.tenant_id AND rp.role_id = mr.role_id
            WHERE mr.tenant_id = ? AND mr.membership_id = ?
            ORDER BY rp.permission_key
            """, String.class, tenantId, scope.membershipId());
        return new Grants(keys, scope.tenantAdmin());
    }

    public void requirePermission(CurrentUser user, UUID tenantId, String key) {
        if (!grantsFor(user, tenantId).permissionKeys().contains(key)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your role does not grant access to this workspace");
        }
    }

    public void requireIamManager(CurrentUser user, UUID tenantId) {
        if (!scopeFor(user, tenantId).allBranches()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Tenant or platform administrator access is required");
        }
    }

    public List<Branch> branchesFor(CurrentUser user, UUID tenantId) {
        Scope scope = scopeFor(user, tenantId);
        if (scope.external() && !scope.partnerActive()) return List.of();
        return jdbc.query("""
            SELECT b.id, b.code, b.name, b.name_ar, b.emirate, b.timezone, b.date_format
            FROM branches b
            WHERE b.tenant_id = ? AND b.active AND (CAST(? AS uuid) IS NULL OR b.id = ?) AND (
                ? OR EXISTS (
                    SELECT 1 FROM membership_branch_grants g
                    WHERE g.tenant_id = b.tenant_id AND g.branch_id = b.id AND g.membership_id = ?
                )
            )
            ORDER BY (b.id IS NOT DISTINCT FROM CAST(? AS uuid)) DESC,
                     (b.id IS NOT DISTINCT FROM CAST(? AS uuid)) DESC, b.code
            """, BRANCH_ROW, tenantId, scope.partnerBranch(), scope.partnerBranch(), scope.allBranches(),
            scope.membershipId(), scope.defaultBranchId(), scope.tenantDefaultBranchId());
    }

    public void requireBranchAccess(CurrentUser user, UUID tenantId, UUID branchId) {
        requireBranchAccess(scopeFor(user, tenantId), tenantId, branchId);
    }

    public void requireBranchPermission(CurrentUser user, UUID tenantId, UUID branchId, String key) {
        Scope scope = scopeFor(user, tenantId);
        requireBranchAccess(scope, tenantId, branchId);
        if (!grantsFor(scope, tenantId).permissionKeys().contains(key)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your role does not grant access to this workspace");
        }
    }

    private void requireBranchAccess(Scope scope, UUID tenantId, UUID branchId) {
        if (scope.external() && (!scope.partnerActive() || !branchId.equals(scope.partnerBranch()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have access to this branch");
        }
        Boolean allowed = jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT 1 FROM branches b
                WHERE b.tenant_id = ? AND b.id = ? AND b.active AND (
                    ? OR EXISTS (
                        SELECT 1 FROM membership_branch_grants g
                        WHERE g.tenant_id = b.tenant_id AND g.branch_id = b.id AND g.membership_id = ?
                    )
                )
            )
            """, Boolean.class, tenantId, branchId, scope.allBranches(), scope.membershipId());
        if (!Boolean.TRUE.equals(allowed)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have access to this branch");
        }
    }

    private record Scope(boolean platformAdmin, UUID membershipId, UUID defaultBranchId,
                         UUID tenantDefaultBranchId, boolean tenantAdmin, UUID partnerBranch, boolean partnerActive) {
        boolean external() { return !platformAdmin && partnerBranch != null; }
        boolean allBranches() { return platformAdmin || !external() && tenantAdmin; }
    }

    public record Grants(List<String> permissionKeys, boolean canManageIam) { }

    public record Branch(UUID id, String code, String name, String nameAr, String emirate, String timezone, String dateFormat) { }
}
