package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportInputs.*;
import static com.tmsone.platform.transport.TransportStore.*;

import com.tmsone.platform.master.MasterCatalog;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TransportCatalog {
    private static final String RESOURCES = """
        SELECT a.id,a.code,a.name,a.kind,a.equipment,a.ownership,a.expiry_date,a.capacity_tonnes,a.capacity_pallets,
            a.insurance_expiry, s.effective_availability AS availability, s.readiness_reason, s.blocking_due_on,
            a.cargo_volume_cbm,a.road_height_m AS height_m,a.road_width_m AS width_m,a.road_length_m AS length_m,
            a.road_gross_tonnes AS gross_tonnes,a.road_axle_tonnes AS max_axle_tonnes,a.road_axles AS axles,
            a.inside_length_cm,a.inside_width_cm,a.inside_height_cm,a.door_width_cm,a.door_height_cm,
            a.licence_class AS license_class,left(a.shift_start::text,5) AS shift_start,left(a.shift_end::text,5) AS shift_end,a.default_vehicle_id
        FROM transport_resources a JOIN fleet_resource_readiness s
            ON (s.tenant_id,s.branch_id,s.resource_id)=(a.tenant_id,a.branch_id,a.id)
        WHERE a.tenant_id=? AND a.branch_id=?
        """;
    private static final String ORDER_FIELDS = """
        customer_id=:customerId, customer_reference=:customerReference,
        pickup_location=:pickupLocation, delivery_location=:deliveryLocation,
        pickup_at=:pickupAt, delivery_at=:deliveryAt, cargo_description=:cargoDescription,
        quantity=:quantity, unit=:unit, weight_tonnes=:weightTonnes, equipment=:equipment,
        service_type=:serviceType, rate=:rate, pickup_contact=:pickupContact,
        delivery_contact=:deliveryContact, priority=:priority, instructions=:instructions, status=:status,
        master_data=coalesce(cast(:masterData AS jsonb),master_data),
        master_snapshot=coalesce(cast(:masterSnapshot AS jsonb),master_snapshot)
        """;
    private static final String CUSTOMER_LIST = """
        SELECT id,code,name,contact,email,phone,billing_address,trn,credit_terms_days,sla_notes,notification_preference,active
        FROM transport_customers WHERE tenant_id=? AND branch_id=?
        """;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final TransportStore store;
    private final com.tmsone.platform.settings.OperatingSettings operating;
    private final TransportMasterDefaults masters;

    TransportCatalog(JdbcTemplate jdbc, TransportStore store, com.tmsone.platform.settings.OperatingSettings operating,
                     MasterCatalog masters) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
        this.store = store;
        this.operating = operating;
        this.masters = new TransportMasterDefaults(masters);
    }

    Map<String, Object> lookups(TransportScope scope) {
        String currency = jdbc.queryForObject("SELECT currency FROM tenants WHERE id=?", String.class, scope.tenantId());
        List<Map<String, Object>> resources = store.rows(scope, RESOURCES + " ORDER BY a.code");
        return Map.of(
            "currency", currency,
            "defaults", operating.defaults(scope.tenantId(),scope.branchId()),
            "customers", customers(scope,true),
            "vehicles", resources.stream().filter(row -> "VEHICLE".equals(row.get("kind"))).toList(),
            "trailers", resources.stream().filter(row -> "TRAILER".equals(row.get("kind"))).toList(),
            "drivers", resources.stream().filter(row -> "DRIVER".equals(row.get("kind"))).toList(),
            "containers",store.rows(scope,"""
                SELECT id,code,name,name_ar,(details->>'sizeFt')::integer AS size_ft,details->>'containerType' AS container_type,
                    nullif(details->>'trailerId','')::uuid AS trailer_id,
                    (details->>'maxPayloadTonnes')::numeric AS max_payload_tonnes
                FROM master_data_records WHERE tenant_id=? AND branch_id=? AND kind='CONTAINER' AND active
                ORDER BY code
                """)
        );
    }

    @Transactional
    public Map<String, Object> createCustomer(TransportScope scope, CustomerInput request) {
        return saveCustomer(scope,null,request);
    }

    @Transactional
    public Map<String, Object> createCustomer(UUID tenant,UUID branch,UUID actor,CustomerInput request) {
        return createCustomer(new TransportScope(tenant,branch,actor),request);
    }

    List<Map<String,Object>> customers(TransportScope scope,boolean activeOnly) {
        return store.rows(scope,CUSTOMER_LIST+(activeOnly?" AND active":"")+" ORDER BY name,code");
    }

    @Transactional
    public Map<String, Object> saveCustomer(TransportScope scope,UUID id,CustomerInput request) {
        store.lockBranch(scope);
        boolean creating=id==null;
        String taxRegistration = clean(request.trn());
        if (taxRegistration != null) {
            String country = jdbc.queryForObject("SELECT country_code FROM tenants WHERE id=?", String.class, scope.tenantId());
            validateCustomerTaxRegistration(taxRegistration, country);
        }
        String code = clean(request.code());
        if (code == null) {
            code = creating ? "CUS-" + UUID.randomUUID().toString().substring(0, 8)
                : string(store.require(scope,CUSTOMER_LIST+" AND id=?","Customer",id),"code");
        }
        try {
            var parameters=params(scope,"id",id,"code",code.toUpperCase(Locale.ROOT),"name",request.name().strip(),
                "contact",clean(request.contact()),"email",clean(request.email()),"phone",clean(request.phone()),
                "billingAddress",clean(request.billingAddress()),"trn",taxRegistration,"terms",request.creditTermsDays(),
                "sla",clean(request.slaNotes()),"notification",request.notificationPreference(),"active",request.active());
            if (creating) id=named.queryForObject("""
                INSERT INTO transport_customers(tenant_id,branch_id,code,name,contact,email,phone,billing_address,trn,
                  credit_terms_days,sla_notes,notification_preference,active)
                VALUES (:tenant,:branch,:code,:name,:contact,:email,:phone,:billingAddress,:trn,:terms,:sla,:notification,
                  coalesce(:active,true)) RETURNING id
                """,parameters,UUID.class);
            else {
                int count=named.update("""
                    UPDATE transport_customers SET code=:code,name=:name,contact=:contact,email=:email,phone=:phone,
                      billing_address=:billingAddress,trn=:trn,credit_terms_days=:terms,sla_notes=:sla,
                      notification_preference=:notification,active=coalesce(:active,active)
                    WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                    """,parameters);
                if (count==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Customer was not found in this branch");
            }
        } catch (DuplicateKeyException error) {
            throw conflict("Customer code is already in use in this branch");
        }
        store.audit(scope, creating?"customer.created":"customer.updated", "transport_customer", id);
        return store.require(scope,CUSTOMER_LIST+" AND id=?","Customer",id);
    }

    public static void validateCustomerTaxRegistration(String value, String country) {
        if (value == null) return;
        if ("AE".equals(country.strip()) && !value.matches("[0-9]{15}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Enter a 15-digit UAE customer tax registration number");
        }
        if (!value.matches("[A-Za-z0-9][A-Za-z0-9 -]{0,39}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Enter a customer tax registration number of up to 40 letters, digits, spaces or hyphens");
        }
    }

    @Transactional
    public Map<String, Object> createResource(TransportScope scope, ResourceInput request) {
        store.lockBranch(scope);
        UUID id;
        try {
            id = jdbc.queryForObject("""
                INSERT INTO transport_resources
                    (tenant_id,branch_id,kind,code,name,equipment,capacity_tonnes,capacity_pallets,expiry_date,availability)
                VALUES (?,?,?,?,?,?,?,?,?,?) RETURNING id
                """, UUID.class, scope.tenantId(), scope.branchId(), request.kind(), request.code().strip().toUpperCase(Locale.ROOT),
                request.name().strip(), request.equipment(), request.capacityTonnes(), request.capacityPallets(),
                request.expiryDate(), defaultString(request.availability(), "AVAILABLE"));
        } catch (DuplicateKeyException error) {
            throw conflict("Resource code is already in use for this type in this branch");
        }
        store.audit(scope, "resource.created", "transport_resource", id);
        return store.require(scope, RESOURCES + " AND a.id=?", "Resource", id);
    }

    List<Map<String, Object>> orders(TransportScope scope) {
        return store.orders(scope);
    }

    Map<String, Object> order(TransportScope scope, UUID id) {
        return store.order(scope, id);
    }

    @Transactional
    public Map<String, Object> saveOrder(TransportScope scope, UUID id, OrderInput request) {
        return saveOrder(scope,id,request,null);
    }

    TransportMasterDefaults.Defaults previewOrderMasters(TransportScope scope,OrderInput request,
            tools.jackson.databind.JsonNode acceptedSnapshot) {
        return masters.resolve(scope,request,acceptedSnapshot == null ? null : Map.of("masterSnapshot",acceptedSnapshot));
    }

    @Transactional
    public Map<String, Object> saveOrder(TransportScope scope, UUID id, OrderInput request,
            tools.jackson.databind.JsonNode acceptedSnapshot) {
        store.lockBranch(scope);
        var customer=store.require(scope,CUSTOMER_LIST+" AND id=?","Customer",request.customerId());
        var original=id==null?null:order(scope,id);
        if (Boolean.FALSE.equals(customer.get("active")) && (original==null||!request.customerId().equals(original.get("customerId"))))
            throw invalid("Select an active customer");
        var defaults=original == null ? previewOrderMasters(scope,request,acceptedSnapshot) : masters.resolve(scope,request,original);
        if (request.deliveryAt() != null && request.deliveryAt().isBefore(request.pickupAt())) {
            throw invalid("Delivery deadline must be on or after the pickup appointment");
        }

        String status = defaultString(request.status(), "BOOKED");
        MapSqlParameterSource input = params(scope, "id", id, "status", status, "customerId", request.customerId(),
            "customerReference", clean(request.customerReference()), "pickupLocation", defaults.pickup(),
            "deliveryLocation", defaults.delivery(), "pickupAt", request.pickupAt(), "deliveryAt", request.deliveryAt(),
            "cargoDescription", defaults.cargo(), "quantity", request.quantity(), "unit", defaults.unit(),
            "weightTonnes", request.weightTonnes(), "equipment", request.equipment(), "serviceType", request.serviceType(),
            "rate", request.rate(), "pickupContact", defaults.pickupContact(), "deliveryContact", defaults.deliveryContact(),
            "priority", defaultString(request.priority(), "STANDARD"), "instructions", clean(request.instructions()),
            "masterData",defaults.links(),"masterSnapshot",defaults.snapshot());

        boolean creating = id == null;
        if (creating) {
            id = named.queryForObject("""
                INSERT INTO transport_orders (
                    tenant_id,branch_id,status,customer_id,customer_reference,pickup_location,delivery_location,
                    pickup_at,delivery_at,cargo_description,quantity,unit,weight_tonnes,equipment,service_type,rate,
                    pickup_contact,delivery_contact,priority,instructions,master_data,master_snapshot)
                VALUES (
                    :tenant,:branch,:status,:customerId,:customerReference,:pickupLocation,:deliveryLocation,
                    :pickupAt,:deliveryAt,:cargoDescription,:quantity,:unit,:weightTonnes,:equipment,:serviceType,:rate,
                    :pickupContact,:deliveryContact,:priority,:instructions,coalesce(cast(:masterData AS jsonb),'{}'::jsonb),
                    coalesce(cast(:masterSnapshot AS jsonb),'{}'::jsonb))
                RETURNING id
                """, input, UUID.class);
        } else {
            requireOrderEditable(original);
            if ("BOOKED".equals(original.get("status")) && "DRAFT".equals(status)) {
                throw conflict("A confirmed order cannot be returned to draft");
            }
            named.update("UPDATE transport_orders SET " + ORDER_FIELDS +
                ",updated_at=now() WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id", input);
        }
        store.audit(scope, creating ? "order.created" : "order.updated", "transport_order", id);
        return order(scope, id);
    }

    @Transactional
    public Map<String, Object> actOnOrder(TransportScope scope, UUID id, ActionInput input) {
        store.lockBranch(scope);
        Map<String, Object> row = order(scope, id);
        requireOrderEditable(row);
        String status = switch (input.action()) {
            case "CONFIRM" -> {
                if (!"DRAFT".equals(row.get("status"))) {
                    throw conflict("Only draft orders can be confirmed");
                }
                yield "BOOKED";
            }
            case "CANCEL" -> "CANCELLED";
            default -> throw invalid("Unknown order action");
        };
        if ("CANCELLED".equals(status)) {
            var reason=masters.reason(scope,input.reasonCodeId(),input.note(),Set.of("CANCELLATION"));
            jdbc.update("""
                UPDATE transport_orders SET status='CANCELLED',updated_at=now(),
                    cancellation_reason_code_id=?,cancellation_reason_snapshot=cast(? AS jsonb),cancellation_note=?
                WHERE tenant_id=? AND branch_id=? AND id=?
                """,input.reasonCodeId(),TransportMasterDefaults.snapshot(reason),clean(input.note()),scope.tenantId(),scope.branchId(),id);
        } else {
            jdbc.update("UPDATE transport_orders SET status=?,updated_at=now() WHERE tenant_id=? AND branch_id=? AND id=?",
                status, scope.tenantId(), scope.branchId(), id);
        }
        store.audit(scope, "order." + ("CANCELLED".equals(status) ? "cancelled" : "confirmed"), "transport_order", id);
        return order(scope, id);
    }

    List<Map<String, Object>> loads(TransportScope scope) {
        return store.loads(scope);
    }

    Map<String, Object> load(TransportScope scope, UUID id) {
        return store.load(scope, id);
    }

    @Transactional
    public Map<String, Object> createLoad(TransportScope scope, LoadInput request) {
        store.lockBranch(scope);
        List<Map<String, Object>> orders = selectedOrders(scope, request.orderIds());
        for (Map<String, Object> row : orders) {
            if (!"BOOKED".equals(row.get("status")) || row.get("loadId") != null || row.get("tripId") != null) {
                throw conflict(row.get("reference") + " is not available for load planning");
            }
        }
        Map<String, Object> vehicle = resource(scope, request.vehicleId(), "VEHICLE");
        String equipment = compatibleEquipment(orders, request.equipment());
        checkMatch(equipment, vehicle, "vehicle");
        if (vehicle != null && !"AVAILABLE".equals(vehicle.get("availability"))) {
            throw conflict("The selected vehicle is unavailable");
        }

        BigDecimal weight = sum(orders, "weightTonnes");
        BigDecimal capacity = minimumPositive(request.capacityTonnes(), vehicle == null ? null : amount(vehicle, "capacityTonnes"));
        if (capacity == null) {
            capacity = standardCapacity(equipment);
        }
        if (weight.compareTo(capacity) > 0) {
            throw invalid("Combined order weight exceeds selected load capacity");
        }
        checkPallets(orders, vehicle);
        UUID id = jdbc.queryForObject("""
            INSERT INTO transport_loads (tenant_id,branch_id,name,vehicle_id,equipment,capacity_tonnes,
                                         total_weight_tonnes,total_quantity,total_rate)
            VALUES (?,?,?,?,?,?,?,?,?) RETURNING id
            """, UUID.class, scope.tenantId(), scope.branchId(), clean(request.name()), request.vehicleId(), equipment, capacity,
            weight, sum(orders, "quantity"), sum(orders, "rate"));
        for (UUID orderId : request.orderIds()) {
            jdbc.update("INSERT INTO transport_load_orders (tenant_id,branch_id,load_id,order_id) VALUES (?,?,?,?)",
                scope.tenantId(), scope.branchId(), id, orderId);
            jdbc.update("""
                UPDATE transport_orders SET load_id=?, status='PLANNED', updated_at=now()
                WHERE tenant_id=? AND branch_id=? AND id=?
                """, id, scope.tenantId(), scope.branchId(), orderId);
        }
        store.audit(scope, "load.created", "transport_load", id);
        return load(scope, id);
    }

    @Transactional
    public Map<String, Object> actOnLoad(TransportScope scope, UUID id, ActionInput input) {
        if (!"CANCEL".equals(input.action())) {
            throw invalid("Unknown load action");
        }
        store.lockBranch(scope);
        Map<String, Object> load = load(scope, id);
        if (!"PLANNED".equals(load.get("status"))) {
            throw conflict("Only an unassigned planned load can be cancelled");
        }
        var reason=masters.reason(scope,input.reasonCodeId(),input.note(),Set.of("CANCELLATION"));
        jdbc.update("""
            UPDATE transport_loads SET status='CANCELLED',
                cancellation_reason_code_id=?,cancellation_reason_snapshot=cast(? AS jsonb),cancellation_note=?
            WHERE tenant_id=? AND branch_id=? AND id=?
            """,input.reasonCodeId(),TransportMasterDefaults.snapshot(reason),clean(input.note()),scope.tenantId(),scope.branchId(),id);
        jdbc.update("""
            UPDATE transport_orders SET load_id=NULL,status='BOOKED',updated_at=now()
            WHERE tenant_id=? AND branch_id=? AND load_id=? AND trip_id IS NULL
            """, scope.tenantId(), scope.branchId(), id);
        store.audit(scope, "load.cancelled", "transport_load", id);
        return load(scope, id);
    }

    Map<String, Object> resource(TransportScope scope, UUID resourceId, String kind) {
        if (resourceId == null) {
            return null;
        }
        return store.require(scope, RESOURCES + " AND a.id=? AND a.kind=?", kind.toLowerCase(Locale.ROOT), resourceId, kind);
    }

    List<Map<String, Object>> selectedOrders(TransportScope scope, List<UUID> orderIds) {
        if (new HashSet<>(orderIds).size() != orderIds.size()) {
            throw invalid("An order may be selected only once");
        }
        return orderIds.stream().map(id -> order(scope, id)).toList();
    }

    static String compatibleEquipment(List<Map<String, Object>> orders, String chosen) {
        List<String> required = orders.stream().map(row -> string(row, "equipment")).filter(equipment -> !"ANY".equals(equipment)).distinct().toList();
        if (required.size() > 1) {
            throw invalid("Selected orders require different equipment types");
        }
        if (required.isEmpty()) {
            return defaultString(chosen, "ANY");
        }
        if (chosen != null && !"ANY".equals(chosen) && !chosen.equals(required.getFirst())) {
            throw invalid("Selected equipment does not match the orders");
        }
        return required.getFirst();
    }

    static void checkMatch(String equipment, Map<String, Object> resource, String type) {
        String resourceEquipment = resource == null ? null : string(resource, "equipment");
        if (resourceEquipment != null && !"ANY".equals(resourceEquipment) && !"ANY".equals(equipment)
                && !resourceEquipment.equals(equipment)) {
            throw invalid("The selected " + type + " is incompatible with this equipment requirement");
        }
    }

    static void checkPallets(List<Map<String, Object>> orders, Map<String, Object> resource) {
        if (resource == null || resource.get("capacityPallets") == null) {
            return;
        }
        BigDecimal pallets = orders.stream()
            .filter(row -> Set.of("PALLET", "PALLETS").contains(string(row, "unit").toUpperCase(Locale.ROOT)))
            .map(row -> amount(row, "quantity")).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (pallets.compareTo(amount(resource, "capacityPallets")) > 0) {
            throw invalid("Selected orders exceed pallet capacity");
        }
    }

    static BigDecimal sum(List<Map<String, Object>> orders, String key) {
        return orders.stream().map(order -> amount(order, key)).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    static BigDecimal minimumPositive(BigDecimal first, BigDecimal second) {
        if (second == null || second.signum() == 0) {
            return first;
        }
        return first == null ? second : first.min(second);
    }

    static BigDecimal standardCapacity(String equipment) {
        return BigDecimal.valueOf(switch (equipment) {
            case "REEFER" -> 22;
            case "FLATBED" -> 26;
            case "TANKER" -> 28;
            case "BOX_TRUCK" -> 10;
            case "LOWBED" -> 35;
            default -> 24;
        });
    }

    private static void requireOrderEditable(Map<String, Object> order) {
        if (!Set.of("DRAFT", "BOOKED").contains(order.get("status")) || order.get("loadId") != null || order.get("tripId") != null) {
            throw conflict("Only unassigned draft or booked orders can be edited");
        }
    }

    static MapSqlParameterSource params(TransportScope scope, Object... values) {
        MapSqlParameterSource result = new MapSqlParameterSource()
            .addValue("tenant", scope.tenantId()).addValue("branch", scope.branchId());
        for (int i = 0; i < values.length; i += 2) {
            result.addValue((String) values[i], values[i + 1]);
        }
        return result;
    }

    static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    static String defaultString(String value, String fallback) {
        return Objects.requireNonNullElse(clean(value), fallback);
    }

    static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }
}
