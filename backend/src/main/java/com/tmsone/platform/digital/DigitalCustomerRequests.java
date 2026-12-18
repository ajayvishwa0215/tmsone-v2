package com.tmsone.platform.digital;

import static com.tmsone.platform.digital.DigitalCustomerStore.*;

import com.tmsone.platform.digital.DigitalAccess.Scope;
import com.tmsone.platform.transport.TransportInputs.MasterLinks;
import com.tmsone.platform.transport.TransportInputs.OrderInput;
import com.tmsone.platform.transport.TransportOrderBooking;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
class DigitalCustomerRequests {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final String SCOPE = """
        WHERE r.tenant_id=:tenant AND r.branch_id=:branch
            AND (:internal OR r.customer_id=CAST(:subject AS uuid))
        """;
    private static final String SELECT = """
        SELECT r.id,r.reference,r.customer_id,c.name AS customer_name,r.customer_reference,r.pickup_location,
            r.delivery_location,r.pickup_at,r.delivery_at,r.cargo_description,r.quantity,r.unit,
            r.weight_tonnes,r.equipment,r.service_type,r.target_rate,r.approved_rate,r.pickup_contact,
            r.delivery_contact,r.priority,r.instructions,r.status,r.version,r.order_id,o.reference AS order_reference,
            r.created_at,r.updated_at
        FROM digital_customer_requests r
        JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(r.tenant_id,r.branch_id,r.customer_id)
        LEFT JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.id)=(r.tenant_id,r.branch_id,r.order_id)
        """ + SCOPE;
    private static final Set<String> EDITABLE = Set.of("DRAFT", "RETURNED");
    private static final Set<String> REVIEWABLE = Set.of("SUBMITTED", "UNDER_REVIEW");

    private final DigitalCustomerStore db;
    private final DigitalEvents events;
    private final TransportOrderBooking booking;
    private final DigitalCustomerMasterChoices masterChoices;

    DigitalCustomerRequests(DigitalCustomerStore db, DigitalEvents events, TransportOrderBooking booking,
            DigitalCustomerMasterChoices masterChoices) {
        this.db = db;
        this.events = events;
        this.booking = booking;
        this.masterChoices = masterChoices;
    }

    List<DigitalCustomerMasterChoices.Choice> masterChoices(Scope scope,UUID customer) {
        return masterChoices.list(scope,customer);
    }

    List<DigitalCustomerMasterChoices.Reason> withdrawalReasons(Scope scope,UUID requestId) {
        requireStatus(get(scope,requestId),Set.of("DRAFT","RETURNED","SUBMITTED"),"withdraw");
        return masterChoices.withdrawalReasons(scope);
    }

    List<Map<String, Object>> list(Scope scope) {
        return db.rows(scope, SELECT + " ORDER BY r.updated_at DESC,r.id LIMIT 500");
    }

    Map<String, Object> get(Scope scope, UUID id) {
        return db.one(scope, SELECT + " AND r.id=:id", "Transport request", "id", id);
    }

    Map<String, Object> detail(Scope scope, UUID id) {
        var request = new LinkedHashMap<>(get(scope,id));
        request.put("masterData",storedMasters(scope,id).data());
        if ("WITHDRAWN".equals(request.get("status"))) {
            var row = db.one(scope,"""
                SELECT r.cancellation_reason_snapshot::text AS withdrawal_reason FROM digital_customer_requests r
                """+SCOPE+" AND r.id=:id","Transport request","id",id);
            if (row.get("withdrawalReason") instanceof String snapshot) request.put("withdrawalReason",JSON.readTree(snapshot));
        }
        return Map.of("request", request, "events", db.rows(scope, """
            SELECT action,actor_side,note,occurred_at FROM digital_customer_request_events
            WHERE tenant_id=:tenant AND branch_id=:branch AND request_id=:id
            ORDER BY occurred_at DESC,id
            """, "id", id));
    }

    @Transactional
    public Map<String, Object> create(Scope scope, DigitalCustomerInputs.Request input) {
        var params = fields(scope,input,null);
        UUID id = db.insert("""
            INSERT INTO digital_customer_requests (tenant_id,branch_id,customer_id,customer_reference,pickup_location,
                delivery_location,pickup_at,delivery_at,cargo_description,quantity,unit,weight_tonnes,equipment,service_type,
                target_rate,pickup_contact,delivery_contact,priority,instructions,created_by,master_data,master_snapshot)
            VALUES (:tenant,:branch,:customer,:customerRef,:pickup,:delivery,:pickupAt,:deliveryAt,:cargo,:quantity,
                :unit,:weight,:equipment,:service,:rate,:pickupContact,:deliveryContact,:priority,:instructions,:actor,
                coalesce(cast(:masterData AS jsonb),'{}'::jsonb),coalesce(cast(:masterSnapshot AS jsonb),'{}'::jsonb))
            RETURNING id
            """, params);
        event(scope, id, "CREATE", null);
        return detail(scope, id);
    }

    @Transactional
    public Map<String, Object> edit(Scope scope, UUID id, DigitalCustomerInputs.Request input) {
        lock(scope, id);
        var original = get(scope, id);
        requireStatus(original, EDITABLE, "edit");
        requireVersion(original, input.version());
        if (!input.customerId().equals(original.get("customerId"))) {
            throw invalid("Create a separate request to use a different customer");
        }
        db.update("""
            UPDATE digital_customer_requests SET customer_reference=:customerRef,pickup_location=:pickup,
                delivery_location=:delivery,pickup_at=:pickupAt,delivery_at=:deliveryAt,cargo_description=:cargo,
                quantity=:quantity,unit=:unit,weight_tonnes=:weight,equipment=:equipment,service_type=:service,target_rate=:rate,
                pickup_contact=:pickupContact,delivery_contact=:deliveryContact,priority=:priority,instructions=:instructions,
                master_data=coalesce(cast(:masterData AS jsonb),'{}'::jsonb),
                master_snapshot=coalesce(cast(:masterSnapshot AS jsonb),'{}'::jsonb),
                version=version+1,updated_at=clock_timestamp()
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, fields(scope,input,storedMasters(scope,id)).addValue("id", id));
        event(scope, id, "EDIT", null);
        return detail(scope, id);
    }

    @Transactional
    public Map<String, Object> action(Scope scope, UUID id, DigitalCustomerInputs.RequestAction input) {
        lock(scope, id);
        var request = get(scope, id);
        String action = input.action();
        if (!scope.internal() && !Set.of("SUBMIT", "WITHDRAW").contains(action)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Operations reviewers manage approval and booking");
        }
        if ("CONVERT".equals(action) && "CONVERTED".equals(request.get("status"))) return detail(scope, id);
        requireVersion(request, input.version());

        String note = clean(input.note());
        boolean withdrawal = "WITHDRAW".equals(action);
        if (!withdrawal && input.reasonCodeId() != null) throw invalid("Choose a cancellation reason only when withdrawing a request");
        BigDecimal approved = (BigDecimal) request.get("approvedRate");
        UUID orderId = null;
        String next = switch (action) {
            case "SUBMIT" -> {
                requireStatus(request, EDITABLE, "submit");
                yield "SUBMITTED";
            }
            case "WITHDRAW" -> {
                requireStatus(request, Set.of("DRAFT", "RETURNED", "SUBMITTED"), "withdraw");
                yield "WITHDRAWN";
            }
            case "REVIEW" -> {
                requireStatus(request, Set.of("SUBMITTED"), "start review");
                yield "UNDER_REVIEW";
            }
            case "RETURN", "REJECT" -> {
                requireStatus(request, REVIEWABLE, action.toLowerCase(Locale.ROOT));
                if (note == null) throw invalid("Enter a reason for the customer");
                yield "RETURN".equals(action) ? "RETURNED" : "REJECTED";
            }
            case "APPROVE" -> {
                requireStatus(request, REVIEWABLE, "approve");
                approved = input.approvedRate();
                if (approved == null) throw invalid("Enter the agreed transport rate");
                yield "APPROVED";
            }
            case "CONVERT" -> {
                requireStatus(request, Set.of("APPROVED"), "book order");
                orderId = book(scope, request, approved);
                yield "CONVERTED";
            }
            default -> throw invalid("Unknown request action");
        };
        String reason = null;
        if (withdrawal && input.reasonCodeId() != null) {
            db.one(scope,"SELECT id FROM branches WHERE tenant_id=:tenant AND id=:branch FOR UPDATE","Branch");
            reason = masterChoices.withdrawalSnapshot(scope,input.reasonCodeId(),note);
        }
        db.update(scope, """
            UPDATE digital_customer_requests SET status=:status,approved_rate=:rate,order_id=:orderId,
                cancellation_reason_code_id=:reasonId,cancellation_reason_snapshot=cast(:reason AS jsonb),cancellation_note=:cancellationNote,
                version=version+1,updated_at=clock_timestamp()
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "id", id, "status", next, "rate", approved, "orderId", orderId,
            "reasonId",input.reasonCodeId(),"reason",reason,"cancellationNote",withdrawal ? note : null);
        event(scope, id, action, note);
        return detail(scope, id);
    }

    private UUID book(Scope scope, Map<String, Object> request, BigDecimal approved) {
        var master=storedMasters(scope,(UUID) request.get("id"));
        return booking.book(scope.tenant(), scope.branch(), scope.actor(), new OrderInput(
            (UUID) request.get("customerId"), (String) request.get("customerReference"),
            (String) request.get("pickupLocation"), (String) request.get("deliveryLocation"),
            (LocalDateTime) request.get("pickupAt"), (LocalDateTime) request.get("deliveryAt"),
            (String) request.get("cargoDescription"), (BigDecimal) request.get("quantity"), (String) request.get("unit"),
            (BigDecimal) request.get("weightTonnes"), (String) request.get("equipment"), (String) request.get("serviceType"),
            approved, (String) request.get("pickupContact"), (String) request.get("deliveryContact"),
            (String) request.get("priority"), (String) request.get("instructions"), "BOOKED",master.links()),master.snapshot());
    }

    private StoredMasters storedMasters(Scope scope,UUID id) {
        var row=db.one(scope,"""
            SELECT r.master_data::text AS master_data,r.master_snapshot::text AS master_snapshot
            FROM digital_customer_requests r
            """+SCOPE+" AND r.id=:id","Transport request","id",id);
        return new StoredMasters(JSON.readTree((String)row.get("masterData")),JSON.readTree((String)row.get("masterSnapshot")));
    }

    private void lock(Scope scope, UUID id) {
        db.one(scope, "SELECT r.id FROM digital_customer_requests r " + SCOPE + " AND r.id=:id FOR UPDATE",
            "Transport request", "id", id);
    }

    private void event(Scope scope, UUID id, String action, String note) {
        db.update(scope, """
            INSERT INTO digital_customer_request_events(tenant_id,branch_id,request_id,action,actor_id,actor_side,note)
            VALUES (:tenant,:branch,:id,:action,:actor,:side,:note)
            """, "id", id, "action", action, "side", scope.internal() ? "OPERATIONS" : "CUSTOMER", "note", note);
        events.record(scope, "digital.customer.request." + action.toLowerCase(Locale.ROOT), "digital_customer_request", id);
    }

    private org.springframework.jdbc.core.namedparam.MapSqlParameterSource fields(Scope scope,
            DigitalCustomerInputs.Request input,StoredMasters existing) {
        db.requireCustomer(scope, input.customerId());
        if (input.deliveryAt() != null && input.deliveryAt().isBefore(input.pickupAt())) {
            throw invalid("Delivery deadline must be on or after the pickup appointment");
        }
        MasterLinks previous=existing==null ? null : existing.links();
        MasterLinks links=input.masterData()!=null ? input.masterData() : previous;
        if (links!=null) {
            db.one(scope,"SELECT id FROM branches WHERE tenant_id=:tenant AND id=:branch FOR UPDATE","Branch");
            masterChoices.requireSelections(scope,input.customerId(),links,previous);
        }
        var order=new OrderInput(input.customerId(),input.customerReference(),input.pickupLocation(),input.deliveryLocation(),
            input.pickupAt(),input.deliveryAt(),input.cargoDescription(),input.quantity(),input.unit(),input.weightTonnes(),
            input.equipment(),input.serviceType(),input.targetRate(),input.pickupContact(),input.deliveryContact(),
            input.priority(),input.instructions(),"DRAFT",links);
        var defaults=booking.previewMasters(scope.tenant(),scope.branch(),scope.actor(),order,
            existing==null ? null : existing.snapshot());
        return params(scope, "customer", input.customerId(), "customerRef", clean(input.customerReference()),
            "pickup", defaults.pickup(), "delivery", defaults.delivery(),
            "pickupAt", input.pickupAt(), "deliveryAt", input.deliveryAt(), "cargo", defaults.cargo(),
            "quantity", input.quantity(), "unit", defaults.unit(), "weight", input.weightTonnes(),
            "equipment", input.equipment(), "service", input.serviceType(), "rate", input.targetRate(),
            "pickupContact", defaults.pickupContact(), "deliveryContact", defaults.deliveryContact(),
            "priority", input.priority(), "instructions", clean(input.instructions()),
            "masterData", defaults.links(), "masterSnapshot", defaults.snapshot());
    }

    private record StoredMasters(JsonNode data,JsonNode snapshot) {
        MasterLinks links() { return data.isEmpty() ? null : JSON.treeToValue(data,MasterLinks.class); }
    }

    private static void requireStatus(Map<String, Object> request, Set<String> statuses, String action) {
        if (!statuses.contains(request.get("status"))) throw conflict("Cannot " + action + " a request in this state");
    }

    private static void requireVersion(Map<String, Object> request, Integer version) {
        if (!request.get("version").equals(version)) throw conflict("The request has changed. Refresh its details and try again");
    }
}
