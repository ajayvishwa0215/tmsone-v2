package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialBillingStore.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tmsone.platform.documents.TmsOnePdf;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
class CommercialProformas {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String REGISTER = """
        SELECT p.id,p.reference,p.customer_id,p.customer_name,p.header,p.currency,p.document_on,p.status,
               p.net_amount,p.tax_amount,p.total_amount,p.invoice_id,i.reference AS invoice_reference,
               p.cancelled_reason,p.created_at,p.closed_at
        FROM commercial_proformas p
        LEFT JOIN commercial_invoices i ON (i.tenant_id,i.branch_id,i.id)=(p.tenant_id,p.branch_id,p.invoice_id)
        WHERE p.tenant_id=:tenant AND p.branch_id=:branch
        """;
    private final CommercialBillingStore store;
    private final CommercialBillingService billing;

    CommercialProformas(CommercialBillingStore store, CommercialBillingService billing) {
        this.store = store;
        this.billing = billing;
    }

    List<Map<String, Object>> list(Scope scope) {
        return store.rows(scope, REGISTER + " ORDER BY p.created_at DESC,p.id DESC LIMIT 500");
    }

    Detail detail(Scope scope, UUID id) {
        var document = store.one(scope, "Proforma", REGISTER + " AND p.id=:id", "id", id);
        var snapshot = locked(scope, id, false);
        return new Detail(document, JSON.readValue((String) snapshot.get("snapshot"), QuotedLine[].class), billingSnapshot(snapshot));
    }

    @Transactional
    public Detail create(Scope scope, Create input) {
        store.one(scope, "Branch", """
            SELECT id FROM branches WHERE tenant_id=:tenant AND id=:branch FOR UPDATE
            """);
        var prior = store.rows(scope, """
            SELECT id, header, request::text AS request FROM commercial_proformas
            WHERE tenant_id=:tenant AND branch_id=:branch AND created_by=:actor AND client_token=:token
            """, "token", input.clientToken());
        String request = JSON.writeValueAsString(input.invoice());
        if (!prior.isEmpty()) {
            var previous = prior.getFirst();
            if (!java.util.Objects.equals(previous.get("header"), clean(input.header()))
                    || !JSON.readTree((String) previous.get("request")).equals(JSON.readTree(request))) {
                throw conflict("This proforma submission has already been used");
            }
            return detail(scope, (UUID) previous.get("id"));
        }
        var quote = billing.prepare(scope, input.invoice());
        UUID id = store.insert(scope, """
            INSERT INTO commercial_proformas(tenant_id,branch_id,client_token,customer_id,customer_name,header,currency,
                document_on,net_amount,tax_amount,total_amount,request,snapshot,billing_snapshot,created_by)
            VALUES(:tenant,:branch,:token,:customer,:name,:header,:currency,:day,:net,:tax,:total,
                cast(:request AS jsonb),cast(:snapshot AS jsonb),cast(:billing AS jsonb),:actor) RETURNING id
            """, "token", input.clientToken(), "customer", quote.customerId(), "name", quote.customerName(),
            "header", clean(input.header()), "currency", scope.currency(), "day", input.invoice().invoiceDate(),
            "net", quote.net(), "tax", quote.tax(), "total", quote.total(), "request", request, "snapshot", encode(quote),
            "billing", JSON.writeValueAsString(quote.billingSnapshot()));
        audit(scope, id, "created");
        return detail(scope, id);
    }

    @Transactional
    public Map<String, Object> convert(Scope scope, UUID id) {
        var previous = locked(scope, id, true);
        if ("CONVERTED".equals(previous.get("status"))) {
            return billing.details(scope, (UUID) previous.get("invoiceId"));
        }
        requireOpen(previous);
        var input = JSON.readValue((String) previous.get("request"), CommercialBillingInputs.Invoice.class);
        var quote = billing.prepare(scope, input, billingSnapshot(previous));
        JsonNode expected = JSON.readTree((String) previous.get("snapshot"));
        if (!expected.equals(JSON.readTree(encode(quote)))
                || quote.total().compareTo(decimal(previous, "totalAmount")) != 0
                || !scope.currency().equals(previous.get("currency"))) {
            throw conflict("Pricing or job details have changed. Review and save a revised proforma before converting.");
        }
        var invoice = billing.createPrepared(scope, input, quote);
        @SuppressWarnings("unchecked")
        UUID invoiceId = (UUID) ((Map<String, Object>) invoice.get("invoice")).get("id");
        store.update(scope, """
            UPDATE commercial_proformas SET status='CONVERTED',invoice_id=:invoice,closed_at=clock_timestamp(),closed_by=:actor
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "id", id, "invoice", invoiceId);
        audit(scope, id, "converted");
        return invoice;
    }

    @Transactional
    public Detail cancel(Scope scope, UUID id, Cancel input) {
        var previous = locked(scope, id, true);
        if ("CANCELLED".equals(previous.get("status"))) return detail(scope, id);
        requireOpen(previous);
        store.update(scope, """
            UPDATE commercial_proformas SET status='CANCELLED',cancelled_reason=:reason,closed_at=clock_timestamp(),closed_by=:actor
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "id", id, "reason", input.reason().strip());
        audit(scope, id, "cancelled");
        return detail(scope, id);
    }

    ResponseEntity<byte[]> pdf(Scope scope, UUID id, boolean ar, String layout) {
        if (!List.of("detail", "summary", "material").contains(layout)) throw invalid("Choose a supported proforma layout");
        Detail detail = detail(scope, id);
        var row = detail.proforma();
        var document = TmsOnePdf.document(ar, true, "Proforma Invoice", "فاتورة مبدئية", row.get("reference"))
            .note("Customer", "العميل", row.get("customerName"))
            .note("Document date", "تاريخ المستند", row.get("documentOn"))
            .note("Header", "عنوان الفاتورة", row.get("header"))
            .note("Status", "الحالة", status(row.get("status"), ar))
            .note("Currency", "العملة", row.get("currency"));
        if (detail.billing() != null) {
            var profile = detail.billing().profile();
            document.note("Payment terms in days", "شروط الدفع بالأيام", detail.billing().paymentTermsDays())
                .note("Seller registered address", "العنوان المسجل للبائع", profile.sellerAddress())
                .note("Seller tax ID", "رقم التعريف الضريبي للبائع", profile.sellerTaxId())
                .note("Customer billing address", "عنوان فوترة العميل", profile.customerAddress())
                .note("Customer tax ID", "رقم التعريف الضريبي للعميل", profile.customerTaxId());
        }
        if ("detail".equals(layout)) {
            document.table(ar ? List.of("الطلب", "العمل", "المادة", "البيان", "الكمية", "الصافي")
                : List.of("Order", "Job", "Material", "Description", "Quantity", "Net amount"),
                java.util.Arrays.stream(detail.lines()).map(line -> List.of(line.order(), line.job(), line.material(),
                    line.line().description(), line.line().quantity(), line.line().net())).toList());
        } else if ("material".equals(layout)) {
            var groups = java.util.Arrays.stream(detail.lines()).collect(Collectors.groupingBy(QuotedLine::material,
                java.util.TreeMap::new, Collectors.reducing(BigDecimal.ZERO, line -> line.line().net(), BigDecimal::add)));
            document.table(ar ? List.of("المادة", "الصافي") : List.of("Material", "Net amount"),
                groups.entrySet().stream().map(entry -> List.of(entry.getKey(), entry.getValue())).toList());
        }
        return document.note("Net amount", "الصافي", row.get("netAmount"))
            .note("Estimated tax", "الضريبة المقدرة", row.get("taxAmount"))
            .note("Total", "الإجمالي", row.get("totalAmount"))
            .note("Use", "الاستخدام", ar ? "للمراجعة قبل إصدار الفاتورة النهائية" : "For review before final invoice issuance")
            .download(row.get("reference") + ".pdf");
    }

    private static String status(Object value, boolean ar) {
        return switch (String.valueOf(value)) {
            case "CONVERTED" -> ar ? "محولة" : "Converted";
            case "CANCELLED" -> ar ? "ملغاة" : "Cancelled";
            default -> ar ? "مفتوحة" : "Open";
        };
    }

    private Map<String, Object> locked(Scope scope, UUID id, boolean lock) {
        return store.one(scope, "Proforma", """
            SELECT status,currency,total_amount,request::text AS request,snapshot::text AS snapshot,
                   billing_snapshot::text AS billing_snapshot,invoice_id
            FROM commercial_proformas WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """ + (lock ? " FOR UPDATE" : ""), "id", id);
    }

    private static CommercialBillingService.BillingSnapshot billingSnapshot(Map<String,Object> row) {
        String saved = (String) row.get("billingSnapshot");
        return saved == null ? null : JSON.readValue(saved, CommercialBillingService.BillingSnapshot.class);
    }

    private static void requireOpen(Map<String, Object> row) {
        if (!"OPEN".equals(row.get("status"))) throw conflict("Only open proformas can be changed");
    }

    private static String encode(CommercialBillingService.Prepared quote) {
        var byOrder = quote.orders().stream().collect(Collectors.toMap(order -> (UUID) order.get("orderId"), Function.identity()));
        var snapshot = quote.lines().stream().map(taxed -> {
            var line = taxed.line();
            var source = byOrder.get(line.orderId());
            var material = "PROJECT_JOB".equals(line.pricingSource()) ? line.description() : text(source, "cargoDescription");
            return new QuotedLine(text(source, "orderReference"), text(source, "jobReference"), text(source, "projectReference"),
                text(source, "deliveryOrderReference"), text(source, "containerCode"), material, line,
                taxed.tax().categoryId() == null ? null : taxed.tax());
        }).toList();
        return JSON.writeValueAsString(snapshot);
    }

    private static String text(Map<String, Object> source, String key) {
        return source.get(key) == null ? "" : source.get(key).toString();
    }

    private void audit(Scope scope, UUID id, String action) {
        store.update(scope, """
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES(:tenant,:actor,:action,'commercial_proforma',:id,jsonb_build_object('branchId',cast(:branch AS uuid)))
            """, "action", "commercial.proforma." + action, "id", id.toString());
    }

    record Create(@NotNull UUID clientToken, @Size(max = 180) String header,
                  @NotNull @Valid CommercialBillingInputs.Invoice invoice) { }
    record Cancel(@NotBlank @Size(max = 500) String reason) { }
    record Detail(Map<String, Object> proforma, QuotedLine[] lines,
                  CommercialBillingService.BillingSnapshot billing) { }
    record QuotedLine(String order, String job, String project, String deliveryOrder, String container,
                      String material, CommercialBillingService.Line line,
                      @JsonInclude(JsonInclude.Include.NON_NULL) InvoiceTax tax) { }
}
