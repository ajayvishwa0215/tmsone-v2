package com.tmsone.platform.digital;

import static com.tmsone.platform.digital.DigitalCustomerStore.*;

import com.tmsone.platform.digital.DigitalAccess.Scope;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class DigitalCustomerMessages {
    private static final String SCOPE = """
        WHERE t.tenant_id=:tenant AND t.branch_id=:branch
            AND (:internal OR t.customer_id=CAST(:subject AS uuid))
        """;
    private static final String SELECT = """
        SELECT t.id,t.customer_id,c.name AS customer_name,t.reference,t.subject,t.status,t.request_id,t.order_id,
            r.reference AS request_reference,o.reference AS order_reference,t.updated_at,m.actor_side AS last_side
        FROM digital_customer_threads t
        JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(t.tenant_id,t.branch_id,t.customer_id)
        LEFT JOIN digital_customer_requests r ON (r.tenant_id,r.branch_id,r.id)=(t.tenant_id,t.branch_id,t.request_id)
        LEFT JOIN transport_orders o
            ON (o.tenant_id,o.branch_id,o.customer_id,o.id)=(t.tenant_id,t.branch_id,t.customer_id,t.order_id)
        LEFT JOIN LATERAL (
            SELECT actor_side FROM digital_customer_messages m
            WHERE (m.tenant_id,m.branch_id,m.thread_id)=(t.tenant_id,t.branch_id,t.id)
            ORDER BY sent_at DESC,id DESC LIMIT 1
        ) m ON true
        """ + SCOPE;

    private final DigitalCustomerStore db;
    private final DigitalCustomerRequests requests;
    private final DigitalCustomerShipments shipments;
    private final DigitalEvents events;

    DigitalCustomerMessages(DigitalCustomerStore db, DigitalCustomerRequests requests, DigitalCustomerShipments shipments,
            DigitalEvents events) {
        this.db = db;
        this.requests = requests;
        this.shipments = shipments;
        this.events = events;
    }

    List<Map<String, Object>> list(Scope scope) {
        return db.rows(scope, SELECT + " ORDER BY t.updated_at DESC,t.id LIMIT 500");
    }

    Map<String, Object> detail(Scope scope, UUID id) {
        return Map.of("thread", db.one(scope, SELECT + " AND t.id=:id", "Conversation", "id", id),
            "messages", db.rows(scope, """
                SELECT m.id,m.body,m.actor_side,m.sent_at
                FROM digital_customer_messages m
                JOIN digital_customer_threads t ON (t.tenant_id,t.branch_id,t.id)=(m.tenant_id,m.branch_id,m.thread_id)
                """ + SCOPE + " AND t.id=:id ORDER BY sent_at,m.id", "id", id));
    }

    @Transactional
    public Map<String, Object> create(Scope scope, DigitalCustomerInputs.NewThread input) {
        UUID idCustomer = input.customerId();
        db.requireCustomer(scope, idCustomer);
        if (input.requestId() != null && input.orderId() != null) throw invalid("Link either a request or a shipment");
        if (input.requestId() != null && !idCustomer.equals(requests.get(scope, input.requestId()).get("customerId"))) {
            throw missing("Transport request");
        }
        if (input.orderId() != null && !idCustomer.equals(shipments.get(scope, input.orderId()).get("customerId"))) {
            throw missing("Shipment");
        }
        UUID id = db.insert("""
            INSERT INTO digital_customer_threads(tenant_id,branch_id,customer_id,request_id,order_id,subject,created_by)
            VALUES (:tenant,:branch,:customer,:requestId,:orderId,:title,:actor) RETURNING id
            """, params(scope, "customer", idCustomer, "requestId", input.requestId(), "orderId", input.orderId(),
                "title", input.subject().strip()));
        addMessage(scope, id, input.body());
        return detail(scope, id);
    }

    @Transactional
    public Map<String, Object> reply(Scope scope, UUID id, DigitalCustomerInputs.Reply input) {
        var thread = lock(scope, id);
        if (!"OPEN".equals(thread.get("status"))) throw conflict("Reopen this conversation before replying");
        addMessage(scope, id, input.body());
        return detail(scope, id);
    }

    @Transactional
    public Map<String, Object> action(Scope scope, UUID id, DigitalCustomerInputs.ThreadAction input) {
        if (!scope.internal()) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,
                "Operations users reopen or close conversations");
        }
        var thread = lock(scope, id);
        String status = "CLOSE".equals(input.action()) ? "CLOSED" : "OPEN";
        if (!status.equals(thread.get("status"))) {
            db.update(scope, """
                UPDATE digital_customer_threads SET status=:status,updated_at=clock_timestamp()
                WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                """, "id", id, "status", status);
            events.record(scope, "digital.customer.conversation." + input.action().toLowerCase(Locale.ROOT),
                "digital_customer_thread", id);
        }
        return detail(scope, id);
    }

    private Map<String, Object> lock(Scope scope, UUID id) {
        return db.one(scope, "SELECT t.status FROM digital_customer_threads t " + SCOPE + " AND t.id=:id FOR UPDATE",
            "Conversation", "id", id);
    }

    private void addMessage(Scope scope, UUID id, String content) {
        db.update(scope, """
            INSERT INTO digital_customer_messages(tenant_id,branch_id,thread_id,body,actor_id,actor_side)
            VALUES (:tenant,:branch,:id,:body,:actor,:side)
            """, "id", id, "body", content.strip(), "side", scope.internal() ? "OPERATIONS" : "CUSTOMER");
        db.update(scope, """
            UPDATE digital_customer_threads SET updated_at=clock_timestamp()
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "id", id);
        events.record(scope, "digital.customer.conversation.message_recorded", "digital_customer_thread", id);
    }
}
