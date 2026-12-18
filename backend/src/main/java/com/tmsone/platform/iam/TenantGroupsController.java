package com.tmsone.platform.iam;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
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
@RequestMapping("/api/v1/tenant-groups")
public class TenantGroupsController {
    private static final RowMapper<Group> GROUP_ROW = (rs, row) ->
        new Group(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"));

    private final JdbcTemplate jdbc;
    private final TenantAccess access;

    public TenantGroupsController(JdbcTemplate jdbc, TenantAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    @GetMapping
    public List<Group> list(@AuthenticationPrincipal CurrentUser user) {
        requirePlatformAdmin(user);
        return jdbc.query("SELECT id, code, name FROM tenant_groups ORDER BY lower(name), code", GROUP_ROW);
    }

    @PostMapping
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Group create(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody GroupName request) {
        requirePlatformAdmin(user);
        String name = request.name().strip();
        lockGroupsForWrite();
        requireAvailableName(name, null);

        UUID groupId = UUID.randomUUID();
        String code = "GROUP-" + groupId.toString().replace("-", "").toUpperCase(Locale.ROOT);
        jdbc.update("INSERT INTO tenant_groups (id, code, name) VALUES (?, ?, ?)", groupId, code, name);
        audit(user, groupId, "tenant.group.created", code, null, name);
        return new Group(groupId, code, name);
    }

    @PutMapping("/{groupId}")
    @Transactional
    public Group rename(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID groupId,
                        @Valid @RequestBody GroupName request) {
        requirePlatformAdmin(user);
        String name = request.name().strip();
        lockGroupsForWrite();
        Group previous = jdbc.query("SELECT id, code, name FROM tenant_groups WHERE id = ?", GROUP_ROW, groupId)
            .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Tenant group not found"));
        if (previous.name().equals(name)) return previous;

        requireAvailableName(name, groupId);
        jdbc.update("UPDATE tenant_groups SET name = ? WHERE id = ?", name, groupId);
        audit(user, groupId, "tenant.group.updated", previous.code(), previous.name(), name);
        return new Group(groupId, previous.code(), name);
    }

    private void requirePlatformAdmin(CurrentUser user) {
        if (!access.isPlatformAdmin(user)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Platform administrator access required");
        }
    }

    private void lockGroupsForWrite() {
        // Serialize name changes with the lookup-or-create path for legacy tenant clients.
        jdbc.execute("LOCK TABLE tenant_groups IN SHARE ROW EXCLUSIVE MODE");
    }

    private void requireAvailableName(String name, UUID groupId) {
        Boolean exists = jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT 1 FROM tenant_groups
                WHERE lower(btrim(name)) = lower(?) AND id IS DISTINCT FROM CAST(? AS uuid)
            )
            """, Boolean.class, name, groupId);
        if (Boolean.TRUE.equals(exists)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tenant group name already exists");
        }
    }

    private void audit(CurrentUser user, UUID groupId, String action, String code, String before, String after) {
        jdbc.update("""
            INSERT INTO audit_events (actor_user_id, event_key, entity_type, entity_id, detail)
            VALUES (?, ?, 'tenant_group', ?, jsonb_build_object('code', CAST(? AS text),
                'before', CAST(? AS text), 'after', CAST(? AS text)))
            """, user.id(), action, groupId.toString(), code, before, after);
    }

    public record GroupName(@NotBlank @Size(max = 180) String name) { }
    public record Group(UUID id, String code, String name) { }
}
