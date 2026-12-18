package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportCatalog.clean;
import static com.tmsone.platform.transport.TransportCatalog.conflict;
import static com.tmsone.platform.transport.TransportCatalog.defaultString;
import static com.tmsone.platform.transport.TransportCatalog.invalid;

import com.tmsone.platform.assistant.AssistantDraftAction;
import com.tmsone.platform.master.MasterCatalog;
import com.tmsone.platform.transport.TransportInputs.OrderInput;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
class AssistantOrderDraft implements AssistantDraftAction {
    private final TransportCatalog catalog;
    private final MasterCatalog masters;
    private final IntakeOrderDraft draft;
    private final JdbcTemplate jdbc;
    private final Validator validator;
    private final ObjectMapper json;

    AssistantOrderDraft(TransportCatalog catalog, MasterCatalog masters, IntakeOrderDraft draft,
                        JdbcTemplate jdbc, Validator validator, ObjectMapper json) {
        this.catalog = catalog;
        this.masters = masters;
        this.draft = draft;
        this.jdbc = jdbc;
        this.validator = validator;
        this.json = json;
    }

    @Override
    public boolean supports(Kind kind) {
        return kind == Kind.ORDER_DRAFT;
    }

    @Override
    public Map<String, List<Option>> options(Context context, Kind kind, String reference) {
        var customers = catalog.customers(scope(context), true).stream()
            .map(customer -> new Option(customer.get("id").toString(), customer.get("code").toString(),
                customer.get("name").toString())).toList();
        var locations = masters.list(context.tenantId(), context.branchId(), "LOCATION").stream()
            .filter(MasterCatalog.Entry::active)
            .map(location -> new Option(location.id().toString(), location.code(), location.name())).toList();
        return Map.of("customers", customers, "locations", locations);
    }

    @Override
    public Review preview(Context context, Kind kind, JsonNode input) {
        var details = new LinkedHashMap<String, Object>();
        var prepared = prepare(context, input);
        var order = prepared.order();
        var customer = customer(context, order);
        put(details, "customer", customer.name());
        put(details, "customerCode", customer.code());
        put(details, "currency", customer.currency());
        put(details, "timezone", customer.timezone());
        put(details, "status", order.status());
        put(details, "customerReference", order.customerReference());
        put(details, "pickupLocation", order.pickupLocation());
        put(details, "deliveryLocation", order.deliveryLocation());
        put(details, "pickupAt", order.pickupAt().toString());
        put(details, "deliveryAt", order.deliveryAt() == null ? null : order.deliveryAt().toString());
        put(details, "cargoDescription", order.cargoDescription());
        put(details, "quantity", order.quantity().toPlainString());
        put(details, "unit", order.unit());
        put(details, "weightTonnes", order.weightTonnes().toPlainString());
        put(details, "equipment", order.equipment());
        put(details, "serviceType", order.serviceType());
        put(details, "rate", order.rate().toPlainString());
        put(details, "pickupContact", order.pickupContact());
        put(details, "deliveryContact", order.deliveryContact());
        put(details, "priority", order.priority());
        put(details, "instructions", order.instructions());
        JsonNode masterSnapshot = TransportMasterDefaults.json(prepared.masterSnapshot());
        if (masterSnapshot != null && !masterSnapshot.isEmpty()) {
            var summary = new LinkedHashMap<String, Object>();
            masterSnapshot.properties().forEach(field -> {
                JsonNode linked = field.getValue();
                summary.put(field.getKey(), Map.of("id", linked.path("id").asText(), "label", linked.path("name").asText(),
                    "reference", linked.path("code").asText(), "version", linked.path("version").asInt()));
            });
            details.put("masterData", summary);
        }
        return new Review(order.customerReference(), details);
    }

    @Override
    public Result apply(Context context, Kind kind, JsonNode input, Review review, UUID requestId) {
        var order = prepare(context, input).order();
        var saved = draft.create(context.tenantId(), context.branchId(), context.user().id(), order);
        return new Result(TransportStore.string(saved, "reference"), "orders", TransportStore.uuid(saved, "id"));
    }

    private PreparedOrder prepare(Context context, JsonNode input) {
        if (input == null || !input.isObject()) throw invalid("Enter the order details");
        OrderInput provided;
        try {
            provided = json.treeToValue(input, OrderInput.class);
        } catch (JacksonException failure) {
            throw invalid("Check the order fields, date format and selected records");
        }
        if (provided.customerId() == null) throw invalid("Select an active customer");
        if (clean(provided.customerReference()) == null) throw invalid("Enter a customer reference");
        var defaults = catalog.previewOrderMasters(scope(context), provided, null);
        var resolved = new OrderInput(provided.customerId(), clean(provided.customerReference()), defaults.pickup(),
            defaults.delivery(), provided.pickupAt(), provided.deliveryAt(), defaults.cargo(), decimal(provided.quantity()),
            defaults.unit(), decimal(provided.weightTonnes()), provided.equipment(), provided.serviceType(), decimal(provided.rate()),
            defaults.pickupContact(), defaults.deliveryContact(), defaultString(provided.priority(), "STANDARD"),
            clean(provided.instructions()), "DRAFT", provided.masterData());
        validator.validate(resolved).stream().sorted(Comparator.comparing(error -> error.getPropertyPath().toString()))
            .findFirst().ifPresent(error -> { throw invalid("Review " + error.getPropertyPath() + " before creating the draft"); });
        if (resolved.deliveryAt() != null && resolved.deliveryAt().isBefore(resolved.pickupAt())) {
            throw invalid("Delivery deadline must be on or after the pickup appointment");
        }
        return new PreparedOrder(resolved, defaults.snapshot());
    }

    private Customer customer(Context context, OrderInput order) {
        var customer = jdbc.query("""
            SELECT c.name,c.code,b.timezone,t.currency,EXISTS (
                SELECT 1 FROM transport_orders o WHERE o.tenant_id=c.tenant_id AND o.branch_id=c.branch_id
                    AND o.customer_id=c.id AND lower(btrim(o.customer_reference))=lower(?)
            ) AS duplicate
            FROM transport_customers c
            JOIN branches b ON (b.tenant_id,b.id)=(c.tenant_id,c.branch_id)
            JOIN tenants t ON t.id=c.tenant_id
            WHERE c.tenant_id=? AND c.branch_id=? AND c.id=? AND c.active AND b.active
            """, (rs, row) -> new Customer(rs.getString("name"), rs.getString("code"), rs.getString("currency").strip(),
                rs.getString("timezone"), rs.getBoolean("duplicate")),
            order.customerReference(), context.tenantId(), context.branchId(), order.customerId()).stream().findFirst()
            .orElseThrow(() -> invalid("Select an active customer"));
        if (customer.duplicate()) throw conflict("An order already uses this reference for the selected customer");
        return customer;
    }

    private static void put(Map<String, Object> details, String field, Object value) {
        if (value != null) details.put(field, value);
    }

    private static BigDecimal decimal(BigDecimal value) {
        if (value == null) return null;
        if ((long) value.precision() - value.scale() > 14 || value.scale() > 100) {
            throw invalid("Enter a quantity, weight and rate within the supported decimal range");
        }
        return value.stripTrailingZeros();
    }

    private static TransportScope scope(Context context) {
        return new TransportScope(context.tenantId(), context.branchId(), context.user().id());
    }

    private record Customer(String name, String code, String currency, String timezone, boolean duplicate) { }
    private record PreparedOrder(OrderInput order, String masterSnapshot) { }
}
