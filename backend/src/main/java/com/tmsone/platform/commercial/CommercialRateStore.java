package com.tmsone.platform.commercial;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class CommercialRateStore {
    static final String RATE_SELECT = """
        SELECT r.*,c.customer_id,c.code AS contract_code,c.name AS contract_name,u.name AS customer_name
        FROM commercial_rate_versions r
        JOIN commercial_contracts c ON (c.tenant_id,c.branch_id,c.id)=(r.tenant_id,r.branch_id,r.contract_id)
        JOIN transport_customers u ON (u.tenant_id,u.branch_id,u.id)=(c.tenant_id,c.branch_id,c.customer_id)
        WHERE r.tenant_id=? AND r.branch_id=?
        """;

    static final RowMapper<Rate> RATE_ROW = (rs, row) -> new Rate(
        uuid(rs, "id"), uuid(rs, "contract_id"), uuid(rs, "customer_id"), rs.getString("contract_code"),
        rs.getString("contract_name"), rs.getString("customer_name"), rs.getInt("version_no"),
        rs.getString("origin"), rs.getString("destination"), rs.getString("equipment"), rs.getString("service_type"),
        rs.getString("basis"), rs.getString("currency").strip(), rs.getBigDecimal("unit_rate"),
        rs.getBigDecimal("variable_km_rate"), rs.getBigDecimal("minimum_charge"), rs.getBigDecimal("fuel_surcharge_pct"),
        rs.getObject("effective_from", LocalDate.class), rs.getObject("effective_to", LocalDate.class),
        rs.getString("status"), rs.getString("notes"),uuid(rs,"lane_id"),uuid(rs,"origin_zone_id"),uuid(rs,"destination_zone_id"),
        rs.getBigDecimal("minimum_tonnes"),rs.getBigDecimal("below_tonnes"));

    private final JdbcTemplate jdbc;

    CommercialRateStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Scope scope(UUID tenantId, UUID branchId) {
        return jdbc.query("""
            SELECT t.currency,b.timezone,t.money_decimals FROM tenants t
            JOIN branches b ON b.tenant_id=t.id WHERE t.id=? AND b.id=?
            """, (rs, row) -> new Scope(tenantId, branchId, rs.getString(1).strip(),
            ZoneId.of(rs.getString(2)), rs.getInt(3)), tenantId, branchId)
            .stream().findFirst().orElseThrow(() -> missing("Branch"));
    }

    List<Rate> list(Scope scope) {
        return jdbc.query(RATE_SELECT + " ORDER BY c.code,r.version_no DESC", RATE_ROW, scope.tenant(), scope.branch());
    }

    Rate rate(Scope scope, UUID rateId) {
        return jdbc.query(RATE_SELECT + " AND r.id=?", RATE_ROW, scope.tenant(), scope.branch(), rateId)
            .stream().findFirst().orElseThrow(() -> missing("Rate version"));
    }

    List<CommercialRateCharge> charges(Scope scope, UUID rateId) {
        return jdbc.query("""
            SELECT code,amount FROM commercial_rate_accessorials
            WHERE tenant_id=? AND branch_id=? AND rate_version_id=? ORDER BY code
            """, (rs, row) -> new CommercialRateCharge(rs.getString(1), rs.getBigDecimal(2)),
            scope.tenant(), scope.branch(), rateId);
    }

    List<Contract> contracts(Scope scope) {
        return jdbc.query("""
            SELECT id,customer_id,code,name FROM commercial_contracts WHERE tenant_id=? AND branch_id=? ORDER BY code
            """, (rs, row) -> new Contract(uuid(rs, "id"), uuid(rs, "customer_id"), rs.getString("code"), rs.getString("name")),
            scope.tenant(), scope.branch());
    }

    List<Customer> customers(Scope scope) {
        return jdbc.query("""
            SELECT id,code,name FROM transport_customers WHERE tenant_id=? AND branch_id=? ORDER BY name
            """, (rs, row) -> new Customer(uuid(rs, "id"), rs.getString("code"), rs.getString("name")),
            scope.tenant(), scope.branch());
    }

    List<OrderChoice> orderChoices(Scope scope) {
        return jdbc.query("""
            SELECT o.id,o.reference,o.pickup_location,o.delivery_location,c.name FROM transport_orders o
            JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.customer_id)
            WHERE o.tenant_id=? AND o.branch_id=? AND o.status<>'CANCELLED'
            ORDER BY o.created_at DESC,o.reference DESC LIMIT 250
            """, (rs, row) -> new OrderChoice(uuid(rs, "id"), rs.getString("reference"), rs.getString("name"),
                rs.getString("pickup_location"), rs.getString("delivery_location")), scope.tenant(), scope.branch());
    }

    Order order(Scope scope, UUID orderId) {
        return jdbc.query("""
            SELECT o.customer_id,o.pickup_location,o.delivery_location,o.equipment,o.service_type,o.pickup_at,
                o.delivery_at,o.weight_tonnes,o.quantity,o.unit,o.rate,
                coalesce(r.distance_km,(o.master_snapshot#>>'{lane,details,distanceKm}')::numeric) AS distance_km,
                nullif(o.master_data->>'laneId','')::uuid AS lane_id,
                nullif(o.master_snapshot#>>'{pickupLocation,details,zoneId}','')::uuid AS origin_zone_id,
                nullif(o.master_snapshot#>>'{deliveryLocation,details,zoneId}','')::uuid AS destination_zone_id,
                p.condition,p.delivered_quantity
            FROM transport_orders o
            LEFT JOIN transport_pods p ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(o.tenant_id,o.branch_id,o.trip_id,o.id)
            LEFT JOIN transport_routes r ON (r.tenant_id,r.branch_id,r.trip_id)=(o.tenant_id,o.branch_id,coalesce(o.original_trip_id,o.trip_id))
                AND lower(btrim(o.pickup_location))=(SELECT lower(btrim(s.location)) FROM transport_stops s
                    WHERE (s.tenant_id,s.branch_id,s.trip_id)=(o.tenant_id,o.branch_id,r.trip_id)
                        AND s.type='PICKUP' ORDER BY s.sequence LIMIT 1)
                AND lower(btrim(o.delivery_location))=(SELECT lower(btrim(s.location)) FROM transport_stops s
                    WHERE (s.tenant_id,s.branch_id,s.trip_id)=(o.tenant_id,o.branch_id,r.trip_id)
                        AND s.type='DELIVERY' ORDER BY s.sequence DESC LIMIT 1)
            WHERE o.tenant_id=? AND o.branch_id=? AND o.id=?
            """, (rs, row) -> new Order(uuid(rs,"customer_id"),rs.getString("pickup_location"),
            rs.getString("delivery_location"),rs.getString("equipment"),rs.getString("service_type"),
            rs.getObject("pickup_at",LocalDateTime.class),rs.getObject("delivery_at",LocalDateTime.class),
            rs.getBigDecimal("weight_tonnes"),rs.getBigDecimal("quantity"),rs.getString("unit"),
            rs.getBigDecimal("rate"),rs.getBigDecimal("distance_km"),rs.getString("condition"),rs.getBigDecimal("delivered_quantity"),
            uuid(rs,"lane_id"),uuid(rs,"origin_zone_id"),uuid(rs,"destination_zone_id")),
            scope.tenant(), scope.branch(), orderId)
            .stream().findFirst().orElseThrow(() -> missing("Transport order"));
    }

    void lock(Scope scope) {
        jdbc.queryForObject("SELECT id FROM branches WHERE tenant_id=? AND id=? FOR UPDATE", UUID.class,
            scope.tenant(), scope.branch());
    }

    void customer(Scope scope, UUID id) {
        if (id == null || !jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM transport_customers WHERE tenant_id=? AND branch_id=? AND id=?)
            """, Boolean.class, scope.tenant(), scope.branch(), id)) throw invalid("Select a customer in this branch");
    }

    void audit(Scope scope, UUID actor, String event, String type, UUID entity, String message) {
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (?,?,?,?,?,jsonb_build_object('branchId',?::uuid,'reason',?::text))
            """, scope.tenant(), actor, event, type, entity.toString(), scope.branch(), message);
    }

    static UUID uuid(ResultSet rs, String column) throws SQLException { return rs.getObject(column, UUID.class); }
    static ResponseStatusException invalid(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    static ResponseStatusException missing(String object) { return new ResponseStatusException(HttpStatus.NOT_FOUND, object + " was not found in this branch"); }
    static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT, message); }

    record Scope(UUID tenant, UUID branch, String currency, ZoneId zone, int decimals) {
        LocalDate today() { return LocalDate.now(zone); }
    }
    record Rate(UUID id, UUID contractId, UUID customerId, String contractCode, String contractName, String customerName,
                int versionNo, String origin, String destination, String equipment, String serviceType, String basis,
                String currency, BigDecimal unitRate, BigDecimal variableKmRate, BigDecimal minimumCharge,
                BigDecimal fuelSurchargePct, LocalDate effectiveFrom, LocalDate effectiveTo, String status, String notes,
                UUID laneId,UUID originZoneId,UUID destinationZoneId,BigDecimal minimumTonnes,BigDecimal belowTonnes) { }
    record Detail(Rate rate, List<CommercialRateCharge> accessorials, List<Map<String, Object>> events) { }
    record Contract(UUID id, UUID customerId, String code, String name) { }
    record Customer(UUID id, String code, String name) { }
    record OrderChoice(UUID id, String reference, String customerName, String origin, String destination) { }
    record Order(UUID customer, String origin, String destination, String equipment, String serviceType, LocalDateTime pickup,
                 LocalDateTime delivery, BigDecimal tonnes, BigDecimal quantity, String unit, BigDecimal orderRate,
                 BigDecimal distanceKm, String deliveryCondition, BigDecimal deliveredQuantity,UUID laneId,UUID originZoneId,UUID destinationZoneId) { }
    record Workspace(String currency, LocalDate businessDate, List<Customer> customers, List<Contract> contracts,
                     List<Rate> rates, List<OrderChoice> orders, com.tmsone.platform.settings.OperatingSettings.Defaults defaults,
                     List<CommercialMasterCodes.Choice> chargeCodes,List<CommercialRatesService.TariffPlace> lanes,
                     List<CommercialRatesService.TariffPlace> zones) { }
}
