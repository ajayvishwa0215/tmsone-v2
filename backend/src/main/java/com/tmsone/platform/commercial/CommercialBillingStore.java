package com.tmsone.platform.commercial;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class CommercialBillingStore {
    private final NamedParameterJdbcTemplate jdbc;
    private final TenantAccess access;

    CommercialBillingStore(NamedParameterJdbcTemplate jdbc, TenantAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    Scope scope(CurrentUser actor, UUID tenant, UUID branch, String operation) {
        access.requireBranchPermission(actor, tenant, branch, "finance." + operation);
        var values = jdbc.queryForList("""
            SELECT t.currency,coalesce(b.tax_rate_override,t.tax_rate) AS tax_rate,t.name,b.timezone,t.country_code
            FROM branches b JOIN tenants t ON t.id=b.tenant_id WHERE t.id=:tenant AND b.id=:branch
            """, new MapSqlParameterSource("tenant", tenant).addValue("branch", branch));
        var row = values.getFirst();
        return new Scope(tenant, branch, actor.id(), (String) row.get("currency"), (BigDecimal) row.get("tax_rate"),
            (String) row.get("name"), ZoneId.of((String) row.get("timezone")), ((String) row.get("country_code")).strip());
    }

    List<Map<String, Object>> rows(Scope scope, String sql, Object... pairs) {
        return jdbc.queryForList(sql, parameters(scope, pairs)).stream().map(CommercialBillingStore::camelRow).toList();
    }

    Map<String, Object> one(Scope scope, String label, String sql, Object... pairs) {
        var rows = rows(scope, sql, pairs);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, label + " not found in this branch");
        return rows.getFirst();
    }

    UUID insert(Scope scope, String sql, Object... pairs) {
        return jdbc.queryForObject(sql, parameters(scope, pairs), UUID.class);
    }

    void update(Scope scope, String sql, Object... pairs) {
        jdbc.update(sql, parameters(scope, pairs));
    }

    void invoiceEvent(Scope scope, UUID id, String action, String note) {
        update(scope, """
            INSERT INTO commercial_invoice_events(tenant_id,branch_id,invoice_id,action,actor_id,notes)
            VALUES (:tenant,:branch,:id,:action,:actor,:note)
            """, "id", id, "action", action, "note", clean(note));
        audit(scope, "commercial.invoice." + action.toLowerCase(java.util.Locale.ROOT), "commercial_invoice", id);
    }

    void settlementEvent(Scope scope, UUID id, String action, String note) {
        update(scope, """
            INSERT INTO commercial_settlement_events(tenant_id,branch_id,settlement_id,action,actor_id,notes)
            VALUES (:tenant,:branch,:id,:action,:actor,:note)
            """, "id", id, "action", action, "note", clean(note));
        audit(scope, "commercial.settlement." + action.toLowerCase(java.util.Locale.ROOT), "commercial_settlement", id);
    }

    private void audit(Scope scope, String event, String type, UUID id) {
        update(scope, """
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (:tenant,:actor,:event,:type,:id,jsonb_build_object('branchId',cast(:branch as uuid)))
            """, "id", id.toString(), "event", event, "type", type);
    }

    private static MapSqlParameterSource parameters(Scope scope, Object... pairs) {
        var params = new MapSqlParameterSource("tenant", scope.tenant()).addValue("branch", scope.branch()).addValue("actor", scope.actor());
        for (int i = 0; i < pairs.length; i += 2) params.addValue((String) pairs[i], pairs[i + 1]);
        return params;
    }

    private static Map<String, Object> camelRow(Map<String, Object> row) {
        var mapped = new LinkedHashMap<String, Object>();
        row.forEach((key, value) -> {
            StringBuilder name = new StringBuilder();
            boolean capitalize = false;
            for (char c : key.toCharArray()) {
                if (c == '_') {
                    capitalize = true;
                } else {
                    name.append(capitalize ? Character.toUpperCase(c) : c);
                    capitalize = false;
                }
            }
            if (value instanceof Date date) value = date.toLocalDate();
            else if (value instanceof Timestamp at) value = at.toInstant();
            mapped.put(name.toString(), value);
        });
        return mapped;
    }

    static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal decimal(Map<String,Object> row, String key) {
        return (BigDecimal) row.get(key);
    }

    static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    record Scope(UUID tenant, UUID branch, UUID actor, String currency, BigDecimal taxRate, String sellerName, ZoneId zone, String countryCode) {
        LocalDate today() { return LocalDate.now(zone); }
    }
}
