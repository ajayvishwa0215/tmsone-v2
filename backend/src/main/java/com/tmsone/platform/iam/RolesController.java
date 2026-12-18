package com.tmsone.platform.iam;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/iam")
public class RolesController {
    private static final String SELECT_ROLES = """
        SELECT r.id, r.code, r.name, r.name_ar, r.description, r.locked_template, r.system_template,
               ARRAY(
                   SELECT rp.permission_key FROM role_permissions rp
                   WHERE rp.role_id = r.id AND rp.tenant_id = r.tenant_id
                   ORDER BY rp.permission_key
               ) AS permission_keys
        FROM roles r
        WHERE r.tenant_id = ?
        """;

    private final JdbcTemplate jdbc;
    private final TenantAccess access;
    private final IamRecordHistory history;

    public RolesController(JdbcTemplate jdbc, TenantAccess access, IamRecordHistory history) {
        this.jdbc = jdbc;
        this.access = access;
        this.history = history;
    }

    @GetMapping("/roles")
    public List<Role> list(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId) {
        access.requirePermission(user, tenantId, "iam.view");
        return jdbc.query(SELECT_ROLES + "ORDER BY r.system_template DESC, r.name, r.code",
            (rs, row) -> readRole(rs), tenantId);
    }

    @GetMapping("/permissions")
    public List<Permission> permissions(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId) {
        access.requirePermission(user, tenantId, "iam.view");
        return permissionCatalog();
    }

    @PostMapping("/roles")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Role create(
            @AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @Valid @RequestBody CreateRole request) {
        access.requireIamManager(user, tenantId);
        String code = request.code().toUpperCase(Locale.ROOT);
        boolean customerAdmin = "SUPERADMIN".equals(code);
        if ((customerAdmin || "TENANT_ADMIN".equals(code)) && !access.isPlatformAdmin(user)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Only platform administrators can create tenant administrator roles");
        }
        Set<String> grants = customerAdmin ? customerAdminGrants(tenantId, request.permissionKeys())
            : validateGrants(request.permissionKeys());
        UUID roleId;
        try {
            roleId = jdbc.queryForObject("""
                INSERT INTO roles (tenant_id, code, name, name_ar, description, system_template, locked_template)
                VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id
                """, UUID.class, tenantId, code, request.name().strip(), optionalText(request.nameAr()),
                optionalText(request.description()), customerAdmin, customerAdmin);
        } catch (DuplicateKeyException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A role with this code already exists in this tenant");
        }
        insertGrants(tenantId, roleId, grants);
        audit(user, tenantId, roleId, "iam.role.created", null);
        return findRole(tenantId, roleId);
    }

    @PutMapping("/roles/{roleId}")
    @Transactional
    public Role update(
            @AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID roleId,
            @Valid @RequestBody UpdateRole request) {
        access.requireIamManager(user, tenantId);
        List<Boolean> locked = jdbc.query("""
            SELECT locked_template OR system_template FROM roles
            WHERE tenant_id = ? AND id = ?
            FOR UPDATE
            """, (rs, row) -> rs.getBoolean(1), tenantId, roleId);
        if (locked.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Role was not found in this tenant");
        }
        if (locked.getFirst()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "System role templates cannot be edited");
        }

        Set<String> grants = validateGrants(request.permissionKeys());
        String before = history.snapshot(IamRecordHistory.Kind.ROLE, tenantId, roleId);
        jdbc.update("""
            UPDATE roles SET name = ?, name_ar = ?, description = ?
            WHERE tenant_id = ? AND id = ?
            """, request.name().strip(), optionalText(request.nameAr()), optionalText(request.description()), tenantId, roleId);
        jdbc.update("DELETE FROM role_permissions WHERE tenant_id = ? AND role_id = ?", tenantId, roleId);
        insertGrants(tenantId, roleId, grants);
        audit(user, tenantId, roleId, "iam.role.updated", before);
        return findRole(tenantId, roleId);
    }

    private Role findRole(UUID tenantId, UUID roleId) {
        return jdbc.queryForObject(SELECT_ROLES + "AND r.id = ?", (rs, row) -> readRole(rs), tenantId, roleId);
    }

    private static Role readRole(ResultSet rs) throws SQLException {
        var permissionKeys = rs.getArray("permission_keys");
        try {
            return new Role(
                rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
                rs.getString("name_ar"), rs.getString("description"), rs.getBoolean("locked_template"),
                rs.getBoolean("system_template"), List.of((String[]) permissionKeys.getArray())
            );
        } finally {
            permissionKeys.free();
        }
    }

    private List<Permission> permissionCatalog() {
        return jdbc.query("""
            SELECT permission_key, module_key, action_key, description, sensitive
            FROM permission_catalog
            ORDER BY module_key, (action_key <> 'view'), action_key
            """, (rs, row) -> new Permission(
                rs.getString("permission_key"), rs.getString("module_key"), rs.getString("action_key"),
                rs.getString("description"), rs.getBoolean("sensitive")
            ));
    }

    private Set<String> customerAdminGrants(UUID tenantId, List<String> requested) {
        if (!requested.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "SuperAdmin permissions use the tenant administrator template");
        }
        Set<String> grants = new LinkedHashSet<>(jdbc.queryForList("""
            SELECT rp.permission_key FROM roles r
            JOIN role_permissions rp ON rp.tenant_id = r.tenant_id AND rp.role_id = r.id
            WHERE r.tenant_id = ? AND r.code = 'TENANT_ADMIN' AND r.system_template AND r.locked_template
            ORDER BY rp.permission_key
            """, String.class, tenantId));
        if (grants.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The tenant administrator permission template is unavailable");
        }
        return grants;
    }

    private Set<String> validateGrants(List<String> requested) {
        Map<String, Permission> catalog = new HashMap<>();
        for (Permission permission : permissionCatalog()) {
            catalog.put(permission.key(), permission);
        }
        Set<String> grants = new LinkedHashSet<>();
        for (String key : requested) {
            Permission permission = catalog.get(key);
            if (permission == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Role contains an unknown permission");
            }
            boolean view = "view".equals(permission.action());
            if ("iam".equals(permission.module()) && !view) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "IAM administration actions are reserved for tenant administrators");
            }
            if (!view) {
                String viewKey = permission.module() + ".view";
                if (!catalog.containsKey(viewKey)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The action requires a module view permission");
                }
                grants.add(viewKey);
            }
            grants.add(key);
        }
        return grants;
    }

    private void insertGrants(UUID tenantId, UUID roleId, Set<String> grants) {
        if (!grants.isEmpty()) {
            jdbc.batchUpdate("""
                INSERT INTO role_permissions (tenant_id, role_id, permission_key)
                VALUES (?, ?, ?)
                """, grants.stream().map(key -> new Object[]{tenantId, roleId, key}).toList());
        }
    }

    private void audit(CurrentUser user, UUID tenantId, UUID roleId, String eventKey, String before) {
        UUID activityId = jdbc.queryForObject("""
            INSERT INTO audit_events (tenant_id, actor_user_id, event_key, entity_type, entity_id, detail)
            VALUES (?, ?, ?, 'role', ?, jsonb_build_object('permissionKeys', ARRAY(
                SELECT permission_key FROM role_permissions
                WHERE tenant_id = ? AND role_id = ? ORDER BY permission_key
            )))
            RETURNING id
            """, UUID.class, tenantId, user.id(), eventKey, roleId.toString(), tenantId, roleId);
        history.capture(user, IamRecordHistory.Kind.ROLE, tenantId, roleId, eventKey, activityId, before);
    }

    private static String optionalText(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    public record Role(
        UUID id, String code, String name, String nameAr, String description,
        boolean lockedTemplate, boolean systemTemplate, List<String> permissionKeys
    ) { }

    public record Permission(String key, String module, String action, String description, boolean sensitive) { }

    public record CreateRole(
        @NotBlank @Size(max = 60) @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9_-]*") String code,
        @NotBlank @Size(max = 120) String name,
        @Size(max = 120) String nameAr,
        @Size(max = 1000) String description,
        @NotNull @Size(max = 1000) List<@NotBlank @Size(max = 120) String> permissionKeys
    ) { }

    public record UpdateRole(
        @NotBlank @Size(max = 120) String name,
        @Size(max = 120) String nameAr,
        @Size(max = 1000) String description,
        @NotNull @Size(max = 1000) List<@NotBlank @Size(max = 120) String> permissionKeys
    ) { }
}
