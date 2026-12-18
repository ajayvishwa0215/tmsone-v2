package com.tmsone.platform.iam;

import com.tmsone.platform.database.DatabaseScope;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
class IamRecordHistory {
    private static final int PAGE_SIZE = 25;
    private static final String BRANCH_UPDATED = "iam.branch.updated";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    IamRecordHistory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
    }

    String snapshot(Kind kind, UUID tenant, UUID id) {
        return jdbc.query(kind.snapshot, rs -> rs.next() ? rs.getString(1) : null, tenant, id);
    }

    void capture(CurrentUser actor, Kind kind, UUID tenant, UUID id, String event, UUID activityId, String before) {
        var client = DatabaseScope.auditClient();
        jdbc.queryForList("""
            SELECT set_config('tmsone.iam_history_tenant', ?, true) AS tenant,
                   set_config('tmsone.audit_browser', ?, true) AS browser,
                   set_config('tmsone.audit_platform', ?, true) AS platform
            """, tenant.toString(), client.browser(), client.platform());
        String after = snapshot(kind, tenant, id);
        jdbc.queryForObject("""
            SELECT tmsone_store_iam_history(?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?)::text
            """, String.class, tenant, kind.name(), id, event, actor.id(),
            before == null ? "{}" : before, after == null ? "{}" : after, activityId);
    }

    void captureBranchUpdate(CurrentUser actor, UUID tenant, UUID branch, String before) {
        UUID activityId = jdbc.queryForObject("""
            WITH snapshots(prior, updated) AS (VALUES (CAST(? AS jsonb), CAST(? AS jsonb)))
            INSERT INTO audit_events (tenant_id, actor_user_id, event_key, entity_type, entity_id, detail)
            SELECT ?, ?, ?, 'branch', ?, jsonb_build_object(
                'before', prior || jsonb_build_object('region', prior->'emirate'),
                'after', updated || jsonb_build_object('region', updated->'emirate'))
            FROM snapshots RETURNING id
            """, UUID.class, before, snapshot(Kind.BRANCH, tenant, branch), tenant, actor.id(), BRANCH_UPDATED, branch.toString());
        capture(actor, Kind.BRANCH, tenant, branch, BRANCH_UPDATED, activityId, before);
    }

    private void scope(UUID tenant) {
        jdbc.queryForObject("SELECT set_config('tmsone.iam_history_tenant', ?, true)", String.class, tenant.toString());
    }

    Page read(Kind kind, UUID tenant, UUID id, String token, boolean includeBranchGrants) {
        Cursor cursor = cursor(token);
        scope(tenant);
        var params = new MapSqlParameterSource()
            .addValue("tenant", tenant).addValue("id", id).addValue("idText", id.toString())
            .addValue("kind", kind.name()).addValue("actionKeys", kind.legacyActions)
            .addValue("includeBranchGrants", includeBranchGrants)
            .addValue("beforeTime", cursor == null ? null : cursor.time())
            .addValue("beforeId", cursor == null ? null : cursor.id()).addValue("pageSize", PAGE_SIZE + 1);
        List<Entry> entries = named.query("""
            SELECT * FROM (
                SELECT h.id,h.action,h.occurred_at,h.actor_user_id,h.actor_name,
                    'CHANGE' AS source,
                    (CASE WHEN :includeBranchGrants OR h.record_kind<>'USER' THEN h.changes ELSE
                        COALESCE((SELECT jsonb_agg(field ORDER BY ordinal)
                          FROM jsonb_array_elements(h.changes) WITH ORDINALITY AS items(field,ordinal)
                          WHERE field->>'field' NOT IN ('branches','default_branch')), '[]'::jsonb)
                    END)::text,h.browser,h.platform
                FROM iam_record_history h
                WHERE h.tenant_id=:tenant AND h.record_kind=:kind AND h.record_id=:id
                UNION ALL
                SELECT a.id,a.event_key,a.occurred_at,a.actor_user_id,u.display_name,'ACTIVITY','[]',NULL,NULL
                FROM audit_events a LEFT JOIN app_users u ON u.id=a.actor_user_id
                WHERE a.tenant_id=:tenant AND a.event_key IN (:actionKeys)
                  AND ((a.entity_id=:idText AND a.entity_type=CASE :kind
                    WHEN 'USER' THEN 'tenant_membership' WHEN 'ROLE' THEN 'role'
                    WHEN 'BRANCH' THEN 'branch' ELSE 'tenant' END)
                    OR (:kind='TENANT' AND a.entity_type='operating_settings' AND a.entity_id=:idText
                        AND a.event_key='operating.organization.updated' AND a.detail->>'branchId' IS NULL)
                    OR (:kind='USER' AND a.entity_type='user' AND a.entity_id=(
                      SELECT m.user_id::text FROM tenant_memberships m WHERE m.tenant_id=:tenant AND m.id=:id)))
                  AND NOT EXISTS (SELECT 1 FROM iam_record_history h WHERE h.tenant_id=:tenant AND h.id=a.id)
            ) history
            WHERE CAST(:beforeTime AS timestamptz) IS NULL
               OR (occurred_at,id)<(CAST(:beforeTime AS timestamptz),CAST(:beforeId AS uuid))
            ORDER BY occurred_at DESC,id DESC LIMIT :pageSize
            """, params, (rs, row) -> new Entry(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getObject(3, OffsetDateTime.class), rs.getObject(4, UUID.class), rs.getString(5),
                rs.getString(6), JSON.readTree(rs.getString(7)), new Client(rs.getString(8), rs.getString(9))));
        List<Entry> page = entries.stream().limit(PAGE_SIZE).toList();
        String next = entries.size() > PAGE_SIZE ? page.getLast().occurredAt() + "|" + page.getLast().id() : null;
        return new Page(page, next);
    }

    private static Cursor cursor(String token) {
        if (token == null) return null;
        try {
            if (token.length() > 95) throw new IllegalArgumentException();
            String[] parts = token.split("\\|", -1);
            if (parts.length != 2) throw new IllegalArgumentException();
            return new Cursor(OffsetDateTime.parse(parts[0]), UUID.fromString(parts[1]));
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException error) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Reload the first page of record history");
        }
    }

    enum Kind {
        USER("""
            SELECT jsonb_build_object('username',u.username,'display_name',u.display_name,'email',u.email,
                'status',m.status,'default_branch',d.code,
                'roles',ARRAY(SELECT r.code FROM membership_roles mr
                  JOIN roles r ON (r.tenant_id,r.id)=(mr.tenant_id,mr.role_id)
                  WHERE (mr.tenant_id,mr.membership_id)=(m.tenant_id,m.id) ORDER BY r.code),
                'branches',ARRAY(SELECT b.code FROM membership_branch_grants g
                  JOIN branches b ON (b.tenant_id,b.id)=(g.tenant_id,g.branch_id)
                  WHERE (g.tenant_id,g.membership_id)=(m.tenant_id,m.id) ORDER BY b.code))
            FROM tenant_memberships m JOIN app_users u ON u.id=m.user_id
            LEFT JOIN branches d ON (d.tenant_id,d.id)=(m.tenant_id,m.default_branch_id)
            WHERE m.tenant_id=? AND m.id=?
            """, "iam.member.created", "iam.member.updated", "iam.branch_assignment.updated",
            "iam.password_recovery.issued", "iam.password_recovery.completed", AccountPasswordChanges.CHANGED, AccountEmailChanges.MEMBER_UPDATED),
        ROLE("""
            SELECT jsonb_build_object('code',r.code,'name',r.name,'name_ar',r.name_ar,'description',r.description,
                'permissions',ARRAY(SELECT permission_key FROM role_permissions rp
                  WHERE (rp.tenant_id,rp.role_id)=(r.tenant_id,r.id) ORDER BY permission_key))
            FROM roles r WHERE r.tenant_id=? AND r.id=?
            """, "iam.role.created", "iam.role.updated"),
        BRANCH("""
            SELECT jsonb_build_object('code',code,'name',name,'name_ar',name_ar,'emirate',emirate,
                'timezone',timezone,'active',active)
            FROM branches WHERE tenant_id=? AND id=?
            """, "iam.branch.created", BRANCH_UPDATED),
        TENANT("""
            SELECT jsonb_build_object('code',t.code,'name',t.name,'name_ar',t.name_ar,'country_code',t.country_code,
                'timezone',t.timezone,'currency',t.currency,'money_decimals',t.money_decimals,
                'default_locale',t.default_locale,'tax_rate',t.tax_rate,'group',g.name,'status',t.status,
                'default_branch',d.code,'concurrent_user_limit',t.concurrent_user_limit,
                'initial_branch_name',initial.name,'initial_branch_region',initial.emirate)
            FROM tenants t LEFT JOIN tenant_groups g ON g.id=t.group_id
            LEFT JOIN branches d ON (d.tenant_id,d.id)=(t.id,t.default_branch_id)
            LEFT JOIN LATERAL (
                SELECT name, emirate FROM branches WHERE tenant_id=t.id ORDER BY created_at, code, id LIMIT 1
            ) initial ON true
            WHERE t.id=? AND t.id=?
            """, "tenant.created", "tenant.updated", "operating.organization.updated", "iam.tenant_default_branch.updated"),
        AUTH_POLICY("""
            SELECT jsonb_build_object('minimum_password_length',min_password_length,
                'require_uppercase',require_uppercase,'require_lowercase',require_lowercase,
                'require_number',require_number,'require_special',require_special,
                'password_expiry_days',password_expiry_days,'max_failed_attempts',max_failed_attempts,
                'lockout_minutes',lockout_minutes,'session_minutes',session_minutes)
            FROM tenant_auth_policies WHERE tenant_id=? AND tenant_id=?
            """, "iam.authentication_policy.updated");

        final String snapshot;
        final List<String> legacyActions;

        Kind(String snapshot, String... legacyActions) {
            this.snapshot = snapshot;
            this.legacyActions = List.of(legacyActions);
        }
    }

    private record Cursor(OffsetDateTime time, UUID id) { }
    record Page(List<Entry> entries, String nextCursor) { }
    record Entry(UUID id, String action, OffsetDateTime occurredAt, UUID actorId, String actorName,
                 String source, JsonNode changes, Client client) { }
    record Client(String browser, String platform) { }
}
