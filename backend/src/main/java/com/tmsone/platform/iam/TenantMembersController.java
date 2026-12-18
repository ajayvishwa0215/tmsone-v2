package com.tmsone.platform.iam;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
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
@RequestMapping("/api/v1/tenants/{tenantId}/iam/members")
public class TenantMembersController {
    private static final String MEMBER_SELECT = """
        SELECT m.id, u.username, u.display_name, u.email, m.status,
            u.id AS user_id, u.is_platform_admin,
            EXISTS (SELECT 1 FROM tenant_memberships other
                    WHERE other.user_id = u.id AND other.tenant_id <> m.tenant_id
                      AND other.status <> 'REMOVED') AS shared_account,
            EXISTS (SELECT 1 FROM membership_roles assigned
                    JOIN roles r ON r.tenant_id = assigned.tenant_id AND r.id = assigned.role_id
                    WHERE assigned.tenant_id = m.tenant_id AND assigned.membership_id = m.id
                      AND (r.code = 'TENANT_ADMIN'
                           OR (r.code = 'SUPERADMIN' AND r.system_template AND r.locked_template))) AS tenant_admin,
            ARRAY(SELECT mr.role_id::text FROM membership_roles mr
                  WHERE mr.tenant_id = m.tenant_id AND mr.membership_id = m.id
                  ORDER BY mr.role_id) AS role_ids
        FROM tenant_memberships m
        JOIN app_users u ON u.id = m.user_id
        WHERE m.tenant_id = ?
        """;
    private static final RowMapper<MemberAccount> MEMBER_ROW = (rs, rowNum) -> new MemberAccount(
        rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("username"), rs.getString("display_name"),
        rs.getString("email"), rs.getString("status"), List.of((String[]) rs.getArray("role_ids").getArray()),
        rs.getBoolean("is_platform_admin"), rs.getBoolean("shared_account"), rs.getBoolean("tenant_admin"));

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate roleQuery;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicyService passwords;
    private final TenantAccess access;
    private final IamRecordHistory history;
    private final AccountEmailChanges emailChanges;

    public TenantMembersController(JdbcTemplate jdbc, PasswordEncoder passwordEncoder, PasswordPolicyService passwords,
                                   TenantAccess access, IamRecordHistory history, AccountEmailChanges emailChanges) {
        this.jdbc = jdbc;
        this.roleQuery = new NamedParameterJdbcTemplate(jdbc);
        this.passwordEncoder = passwordEncoder;
        this.passwords = passwords;
        this.access = access;
        this.history = history;
        this.emailChanges = emailChanges;
    }

    @GetMapping
    public List<Member> list(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId) {
        access.requirePermission(actor, tenantId, "iam.view");
        boolean canManage = access.grantsFor(actor, tenantId).canManageIam();
        boolean platformAdmin = canManage && access.isPlatformAdmin(actor);
        return jdbc.query(MEMBER_SELECT + " AND m.status <> 'REMOVED' ORDER BY lower(u.display_name), u.username",
                MEMBER_ROW, tenantId)
            .stream().map(account -> account.toMember(canManage, platformAdmin)).toList();
    }

    @PostMapping
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Member create(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
                         @Valid @RequestBody NewMember request) {
        access.requireIamManager(actor, tenantId);
        boolean platformAdmin = access.isPlatformAdmin(actor);
        validateRoles(tenantId, request.roleIds(), platformAdmin);
        passwords.validateForTenant(tenantId, request.password());

        UUID accountId;
        try {
            accountId = jdbc.queryForObject("""
                INSERT INTO app_users (username, username_normalized, display_name, email,
                                       password_hash, status, password_changed_at)
                VALUES (?, lower(?), ?, ?, ?, 'ACTIVE', now()) RETURNING id
                """, UUID.class, request.username(), request.username(),
                request.displayName(), request.email(), passwordEncoder.encode(request.password()));
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username or email is already in use.");
        }

        UUID membershipId = jdbc.queryForObject("""
            INSERT INTO tenant_memberships (tenant_id, user_id, status, joined_at)
            VALUES (?, ?, 'ACTIVE', now()) RETURNING id
            """, UUID.class, tenantId, accountId);
        replaceRoles(tenantId, membershipId, request.roleIds());
        audit(actor, tenantId, membershipId, "iam.member.created", "ACTIVE", null);
        return member(tenantId, membershipId).toMember(true, platformAdmin);
    }

    @PutMapping("/{membershipId}")
    @Transactional
    public Member update(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
                         @PathVariable UUID membershipId, @Valid @RequestBody UpdateMember request) {
        access.requireIamManager(actor, tenantId);
        boolean platformAdmin = access.isPlatformAdmin(actor);

        List<MemberTarget> targets = jdbc.query("""
            SELECT u.id, u.is_platform_admin, m.status
            FROM tenant_memberships m
            JOIN app_users u ON u.id = m.user_id
            WHERE m.tenant_id = ? AND m.id = ?
            FOR UPDATE OF u, m
            """, (rs, rowNum) -> new MemberTarget(rs.getObject("id", UUID.class),
            rs.getBoolean("is_platform_admin"), rs.getString("status")),
            tenantId, membershipId);
        if (targets.isEmpty() || "REMOVED".equals(targets.getFirst().status())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Tenant member was not found.");
        }
        MemberTarget target = targets.getFirst();
        if (target.userId().equals(actor.id())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You cannot change your own membership.");
        }
        if (target.platformAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Platform administrator accounts are managed separately.");
        }
        if (!platformAdmin && isTenantAdmin(tenantId, membershipId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only platform administrators can change tenant administrators.");
        }

        validateRoles(tenantId, request.roleIds(), platformAdmin);
        String before = history.snapshot(IamRecordHistory.Kind.USER, tenantId, membershipId);
        jdbc.update("""
            UPDATE tenant_memberships
            SET status = ?, joined_at = CASE WHEN ? = 'ACTIVE' THEN COALESCE(joined_at, now()) ELSE joined_at END
            WHERE tenant_id = ? AND id = ?
            """, request.status(), request.status(), tenantId, membershipId);
        if ("SUSPENDED".equals(request.status())) {
            jdbc.update("""
                UPDATE active_account_sessions SET expires_at = clock_timestamp()
                WHERE account_id = ? AND tenant_id = ? AND expires_at > clock_timestamp()
                """, target.userId(), tenantId);
        }
        replaceRoles(tenantId, membershipId, request.roleIds());
        audit(actor, tenantId, membershipId, "iam.member.updated", request.status(), before);
        return member(tenantId, membershipId).toMember(true, platformAdmin);
    }

    @PutMapping("/{membershipId}/email")
    @Transactional
    public Member updateEmail(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
                              @PathVariable UUID membershipId, @Valid @RequestBody AccountEmailChanges.Change request) {
        access.requireIamManager(actor, tenantId);
        boolean platformAdmin = access.isPlatformAdmin(actor);
        MemberAccount account = jdbc.query(MEMBER_SELECT + " AND m.id = ? FOR UPDATE OF u, m", MEMBER_ROW,
            tenantId, membershipId).stream().findFirst().orElse(null);
        if (account == null || "REMOVED".equals(account.status())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Tenant member was not found.");
        }
        // Read role and ownership restrictions again under the account and membership locks.
        account = member(tenantId, membershipId);
        if (!account.canEditEmail(true, platformAdmin)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This account requires platform administrator email management.");
        }
        emailChanges.update(actor.id(), tenantId, account.userId(), membershipId, account.email(), request);
        return member(tenantId, membershipId).toMember(true, platformAdmin);
    }

    private MemberAccount member(UUID tenantId, UUID membershipId) {
        return jdbc.queryForObject(MEMBER_SELECT + " AND m.id = ?", MEMBER_ROW, tenantId, membershipId);
    }

    private boolean isTenantAdmin(UUID tenantId, UUID membershipId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT 1 FROM membership_roles mr
                JOIN roles r ON r.tenant_id = mr.tenant_id AND r.id = mr.role_id
                WHERE mr.tenant_id = ? AND mr.membership_id = ?
                  AND (r.code = 'TENANT_ADMIN'
                       OR (r.code = 'SUPERADMIN' AND r.system_template AND r.locked_template))
            )
            """, Boolean.class, tenantId, membershipId));
    }

    private void validateRoles(UUID tenantId, List<UUID> roleIds, boolean platformAdmin) {
        if (new HashSet<>(roleIds).size() != roleIds.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Each role can be assigned only once.");
        }
        List<Boolean> protectedRoles = roleQuery.queryForList("""
            SELECT code = 'TENANT_ADMIN' OR (code = 'SUPERADMIN' AND system_template AND locked_template)
            FROM roles WHERE tenant_id = :tenantId AND id IN (:roleIds)
            """, Map.of("tenantId", tenantId, "roleIds", roleIds), Boolean.class);
        if (protectedRoles.size() != roleIds.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Every selected role must belong to this tenant.");
        }
        if (!platformAdmin && protectedRoles.contains(true)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only platform administrators can assign tenant administrator roles.");
        }
    }

    private void replaceRoles(UUID tenantId, UUID membershipId, List<UUID> roleIds) {
        jdbc.update("DELETE FROM membership_roles WHERE tenant_id = ? AND membership_id = ?", tenantId, membershipId);
        jdbc.batchUpdate("""
            INSERT INTO membership_roles (tenant_id, membership_id, role_id) VALUES (?, ?, ?)
            """, roleIds.stream().map(roleId -> new Object[] {tenantId, membershipId, roleId}).toList());
    }

    private void audit(CurrentUser actor, UUID tenantId, UUID membershipId, String eventKey, String status, String before) {
        UUID activityId = jdbc.queryForObject("""
            INSERT INTO audit_events (tenant_id, actor_user_id, event_key, entity_type, entity_id, detail)
            VALUES (?, ?, ?, 'tenant_membership', ?, jsonb_build_object('status', CAST(? AS text), 'roleIds',
                (SELECT jsonb_agg(role_id ORDER BY role_id) FROM membership_roles
                 WHERE tenant_id = ? AND membership_id = ?)))
            RETURNING id
            """, UUID.class, tenantId, actor.id(), eventKey, membershipId.toString(), status, tenantId, membershipId);
        history.capture(actor, IamRecordHistory.Kind.USER, tenantId, membershipId, eventKey, activityId, before);
    }

    public record NewMember(
        @NotBlank @Size(max = 120) @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9._-]*") String username,
        @NotBlank @Size(max = 180) String displayName,
        @Email @Size(max = 254) String email,
        @NotBlank @Size(max = 72) String password,
        @NotEmpty @Size(max = 100) List<@NotNull UUID> roleIds
    ) {
        public NewMember {
            username = username == null ? null : username.strip();
            displayName = displayName == null ? null : displayName.strip();
            email = email == null || email.isBlank() ? null : email.strip().toLowerCase(Locale.ROOT);
        }
    }

    public record UpdateMember(
        @NotEmpty @Size(max = 100) List<@NotNull UUID> roleIds,
        @NotBlank @Pattern(regexp = "ACTIVE|SUSPENDED") String status
    ) { }

    public record Member(UUID id, String username, String displayName, String email, String status, List<String> roleIds,
                         boolean canEditEmail) { }

    private record MemberAccount(UUID id, UUID userId, String username, String displayName, String email, String status,
                                 List<String> roleIds, boolean platformAccount, boolean shared, boolean tenantAdmin) {
        boolean canEditEmail(boolean canManage, boolean platformAdmin) {
            return canManage && !platformAccount && !"REMOVED".equals(status) && (platformAdmin || !shared && !tenantAdmin);
        }

        Member toMember(boolean canManage, boolean platformAdmin) {
            return new Member(id, username, displayName, email, status, roleIds, canEditEmail(canManage, platformAdmin));
        }
    }

    private record MemberTarget(UUID userId, boolean platformAdmin, String status) { }

}
