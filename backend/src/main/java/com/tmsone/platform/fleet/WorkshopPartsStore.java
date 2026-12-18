package com.tmsone.platform.fleet;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
class WorkshopPartsStore {
    static final String JOB_SELECT = """
        SELECT j.*, r.code AS vehicle_code, r.name AS vehicle_name,
            d.code AS driver_code, d.name AS driver_name, repl.code AS replacement_vehicle_code,
            t.reference AS trip_reference,
            COALESCE(ps.spent, 0) AS parts_cost,
            COALESCE(rs.reserved, 0) AS reserved_quantity,
            CASE WHEN j.offroad_at IS NOT NULL
                THEN GREATEST(0, floor(EXTRACT(epoch FROM (
                    COALESCE(j.finished_at, now() AT TIME ZONE b.timezone) - j.offroad_at
                )) / 60))::bigint
                ELSE NULL END AS downtime_minutes
        FROM fleet_work_orders j
        JOIN branches b ON (b.tenant_id,b.id) = (j.tenant_id,j.branch_id)
        JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id) = (j.tenant_id,j.branch_id,j.vehicle_id)
        LEFT JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id) = (j.tenant_id,j.branch_id,j.driver_id)
        LEFT JOIN transport_resources repl ON (repl.tenant_id,repl.branch_id,repl.id) = (j.tenant_id,j.branch_id,j.replacement_vehicle_id)
        LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id) = (j.tenant_id,j.branch_id,j.trip_id)
        LEFT JOIN LATERAL (
            SELECT sum(CASE m.movement_type WHEN 'ISSUE' THEN m.value_amount
                WHEN 'RETURN' THEN -m.value_amount ELSE 0 END) AS spent
            FROM fleet_stock_movements m WHERE (m.tenant_id,m.branch_id,m.job_id) = (j.tenant_id,j.branch_id,j.id)
        ) ps ON true
        LEFT JOIN LATERAL (
            SELECT sum(p.remaining) AS reserved FROM fleet_part_reservations p
            WHERE (p.tenant_id,p.branch_id,p.job_id) = (j.tenant_id,j.branch_id,j.id) AND p.status = 'ACTIVE'
        ) rs ON true
        WHERE j.tenant_id = :tenant AND j.branch_id = :branch
        """;

    static final String MOVEMENT_SELECT = """
        SELECT m.*, p.sku,p.description AS part_description,s.name AS store_name,a.bin,
               j.code AS job_code,r.code AS vehicle_code,receipt.receipt_number AS origin_receipt_number
        FROM fleet_stock_movements m
        JOIN fleet_stock_balances a ON (a.tenant_id,a.branch_id,a.id) = (m.tenant_id,m.branch_id,m.balance_id)
        JOIN fleet_spare_parts p ON (p.tenant_id,p.branch_id,p.id) = (a.tenant_id,a.branch_id,a.part_id)
        JOIN fleet_stores s ON (s.tenant_id,s.branch_id,s.id) = (a.tenant_id,a.branch_id,a.store_id)
        LEFT JOIN fleet_work_orders j ON (j.tenant_id,j.branch_id,j.id) = (m.tenant_id,m.branch_id,m.job_id)
        LEFT JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id) = (j.tenant_id,j.branch_id,j.vehicle_id)
        LEFT JOIN fleet_stock_movements receipt
            ON (receipt.tenant_id,receipt.branch_id,receipt.id)=(m.tenant_id,m.branch_id,m.origin_receipt_id)
        WHERE m.tenant_id = :tenant AND m.branch_id = :branch
        """;

    private final NamedParameterJdbcTemplate sql;

    WorkshopPartsStore(JdbcTemplate jdbc) {
        this.sql = new NamedParameterJdbcTemplate(jdbc);
    }

    MapSqlParameterSource parameters(WorkshopScope scope, Object... keyValues) {
        var args = new MapSqlParameterSource().addValue("tenant", scope.tenantId())
            .addValue("branch", scope.branchId()).addValue("actor", scope.userId());
        for (int n = 0; n < keyValues.length; n += 2) {
            args.addValue((String) keyValues[n], keyValues[n + 1]);
        }
        return args;
    }

    List<Map<String, Object>> list(WorkshopScope scope, String query, Object... keyValues) {
        return sql.queryForList(query, parameters(scope, keyValues)).stream().map(WorkshopPartsStore::camelRow).toList();
    }

    Map<String, Object> get(WorkshopScope scope, String query, String label, Object... keyValues) {
        List<Map<String, Object>> matches = list(scope, query, keyValues);
        if (matches.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, label + " not found in the selected branch");
        }
        return matches.getFirst();
    }

    int update(WorkshopScope scope, String query, Object... keyValues) {
        return sql.update(query, parameters(scope, keyValues));
    }

    UUID insert(WorkshopScope scope, String query, Object... keyValues) {
        return sql.queryForObject(query, parameters(scope, keyValues), UUID.class);
    }

    void lockBranch(WorkshopScope scope) {
        get(scope, "SELECT id FROM branches WHERE tenant_id = :tenant AND id = :branch AND active FOR UPDATE", "Branch");
    }

    LocalDateTime now(WorkshopScope scope) {
        return sql.queryForObject("SELECT now() AT TIME ZONE timezone FROM branches WHERE tenant_id = :tenant AND id = :branch",
            parameters(scope), LocalDateTime.class);
    }

    LocalDate today(WorkshopScope scope) {
        return now(scope).toLocalDate();
    }

    String currency(WorkshopScope scope) {
        return sql.queryForObject("SELECT currency FROM tenants WHERE id = :tenant", parameters(scope), String.class);
    }

    Map<String, Object> asset(WorkshopScope scope, UUID id, String kind) {
        String kindMatch = "DRIVER".equals(kind) ? "kind = 'DRIVER'" : "kind IN ('VEHICLE','TRAILER')";
        return get(scope, """
            SELECT id,code,name,kind,odometer_km,expiry_date,availability FROM transport_resources
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id AND
            """ + kindMatch, "DRIVER".equals(kind) ? "Driver" : "Vehicle", "id", id);
    }

    List<Map<String, Object>> assets(WorkshopScope scope, boolean drivers) {
        return list(scope, """
            SELECT id,code,name,kind,odometer_km,availability,expiry_date FROM transport_resources
            WHERE tenant_id=:tenant AND branch_id=:branch AND (kind = 'DRIVER') = :drivers ORDER BY code
            """, "drivers", drivers);
    }

    List<Map<String, Object>> activeTrips(WorkshopScope scope) {
        return list(scope, """
            SELECT t.id,t.reference,t.status,t.vehicle_id,t.trailer_id,t.driver_id,t.helper_id,r.code AS vehicle_code
            FROM transport_trips t LEFT JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id) = (t.tenant_id,t.branch_id,t.vehicle_id)
            WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.status IN ('DISPATCHED','IN_TRANSIT','DELAYED')
            ORDER BY t.reference
            """);
    }

    boolean assetOnTrip(WorkshopScope scope, UUID id) {
        return Boolean.TRUE.equals(sql.queryForObject("""
            SELECT EXISTS(
                SELECT 1 FROM transport_trips
                WHERE tenant_id = :tenant AND branch_id = :branch AND status IN ('DISPATCHED','IN_TRANSIT','DELAYED')
                AND (:id = vehicle_id OR :id = trailer_id)
            )
            """, parameters(scope, "id", id), Boolean.class));
    }

    Map<String, Object> openJob(WorkshopScope scope, UUID id) {
        var row = get(scope, JOB_SELECT + " AND j.id = :id", "Job card", "id", id);
        if (terminal(text(row, "status"))) {
            throw conflict("Select an open job card");
        }
        return row;
    }

    Map<String, Object> jobDetail(WorkshopScope scope, UUID id) {
        return jobDetail(scope, id, true);
    }

    Map<String, Object> jobDetail(WorkshopScope scope, UUID id, boolean includeMovements) {
        Map<String, Object> result = get(scope, JOB_SELECT + " AND j.id = :id", "Job card", "id", id);
        result.put("events", list(scope, """
            SELECT e.id,e.occurred_at,e.action,e.note,u.display_name AS actor
            FROM fleet_work_order_events e JOIN app_users u ON u.id=e.actor_id
            WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.job_id=:id
            ORDER BY e.occurred_at DESC,e.id
            """, "id", id));
        if (includeMovements) {
            result.put("movements", list(scope, MOVEMENT_SELECT + " AND m.job_id = :id ORDER BY m.posted_date DESC,m.created_at DESC",
                "id", id));
        }
        return result;
    }

    void event(WorkshopScope scope, UUID jobId, LocalDateTime occurredAt, String action, String note) {
        update(scope, """
            INSERT INTO fleet_work_order_events(tenant_id,branch_id,job_id,actor_id,occurred_at,action,note)
            VALUES (:tenant,:branch,:job,:actor,:occurredAt,:action,:note)
            """, "job", jobId, "occurredAt", occurredAt, "action", action, "note", clean(note));
    }

    void audit(WorkshopScope scope, String action, String type, UUID id) {
        update(scope, """
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (:tenant,:actor,:action,:type,:id,jsonb_build_object('branchId',cast(:branch as uuid)))
            """, "action", action, "type", type, "id", id.toString());
    }

    static Map<String, Object> camelRow(Map<String, Object> row) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> cell : row.entrySet()) {
            String[] parts = cell.getKey().split("_");
            StringBuilder key = new StringBuilder(parts[0]);
            for (int n = 1; n < parts.length; n++) {
                key.append(Character.toUpperCase(parts[n].charAt(0))).append(parts[n].substring(1));
            }
            Object value = cell.getValue();
            if (value instanceof Timestamp dateTime) {
                value = dateTime.toLocalDateTime();
            } else if (value instanceof Date date) {
                value = date.toLocalDate();
            }
            result.put(key.toString(), value);
        }
        return result;
    }

    static boolean terminal(String status) {
        return "COMPLETED".equals(status) || "CANCELLED".equals(status);
    }

    static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    static String text(Map<String, Object> value, String key) {
        return value.get(key) == null ? null : value.get(key).toString();
    }

    static UUID id(Map<String, Object> value, String key) {
        return (UUID) value.get(key);
    }

    static BigDecimal number(Map<String, Object> value, String key) {
        Object number = value.get(key);
        return number == null ? BigDecimal.ZERO : new BigDecimal(number.toString());
    }

    static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
