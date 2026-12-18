package com.tmsone.platform.digital;

import com.tmsone.platform.digital.DigitalAccess.Scope;
import java.sql.Date;
import java.sql.Timestamp;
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
class DigitalCustomerStore {
    private final NamedParameterJdbcTemplate jdbc;

    DigitalCustomerStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Map<String, Object>> rows(Scope scope, String query, Object... pairs) {
        return jdbc.queryForList(query, params(scope, pairs)).stream().map(DigitalCustomerStore::camelRow).toList();
    }

    Map<String, Object> one(Scope scope, String query, String entity, Object... pairs) {
        return rows(scope, query, pairs).stream().findFirst().orElseThrow(() -> missing(entity));
    }

    UUID insert(String query, MapSqlParameterSource params) {
        return jdbc.queryForObject(query, params, UUID.class);
    }

    void update(Scope scope, String query, Object... pairs) {
        update(query, params(scope, pairs));
    }

    void update(String query, MapSqlParameterSource params) {
        jdbc.update(query, params);
    }

    DigitalCustomerShipments.Attachment attachment(Scope scope, UUID orderId) {
        return jdbc.query("""
            SELECT p.file_name,p.content_type,p.file_bytes
            FROM transport_orders o JOIN transport_pods p
                ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(o.tenant_id,o.branch_id,o.trip_id,o.id)
            WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.id=:order
                AND (:internal OR o.customer_id=CAST(:subject AS uuid))
                AND o.status <> 'DRAFT' AND p.file_bytes IS NOT NULL
            """, params(scope, "order", orderId), rs -> {
                if (!rs.next()) throw missing("Proof of delivery file");
                return new DigitalCustomerShipments.Attachment(rs.getString(1), rs.getString(2), rs.getBytes(3));
            });
    }

    static MapSqlParameterSource params(Scope scope, Object... pairs) {
        var params = new MapSqlParameterSource("tenant", scope.tenant()).addValue("branch", scope.branch())
            .addValue("actor", scope.actor()).addValue("internal", scope.internal()).addValue("subject", scope.subjectId());
        for (int i = 0; i < pairs.length; i += 2) params.addValue((String) pairs[i], pairs[i + 1]);
        return params;
    }

    private static Map<String, Object> camelRow(Map<String, Object> row) {
        var mapped = new LinkedHashMap<String, Object>();
        row.forEach((key, value) -> {
            StringBuilder name = new StringBuilder();
            boolean capitalize = false;
            for (char character : key.toCharArray()) {
                if (character == '_') capitalize = true;
                else {
                    name.append(capitalize ? Character.toUpperCase(character) : character);
                    capitalize = false;
                }
            }
            if (value instanceof Date date) value = date.toLocalDate();
            else if (value instanceof Timestamp at) {
                value = key.equals("pickup_at") || key.equals("delivery_at") || key.equals("delivered_at")
                    || key.equals("latest_eta") || key.equals("milestone_at") ? at.toLocalDateTime() : at.toInstant();
            }
            mapped.put(name.toString(), value);
        });
        return mapped;
    }

    static UUID customer(Scope scope, UUID requested) {
        if (!scope.internal() && !scope.subjectId().equals(requested)) throw missing("Customer");
        return requested;
    }

    void requireCustomer(Scope scope, UUID id) {
        one(scope, """
            SELECT id FROM transport_customers
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "Customer", "id", customer(scope, id));
    }

    static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    static ResponseStatusException missing(String entity) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, entity + " not found in this workspace");
    }

    static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
