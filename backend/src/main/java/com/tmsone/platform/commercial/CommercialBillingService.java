package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialBillingStore.*;

import com.tmsone.platform.master.MasterCatalog;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class CommercialBillingService {
    private static final tools.jackson.databind.json.JsonMapper JSON=tools.jackson.databind.json.JsonMapper.builder().build();
    private static final String INVOICE_SELECT = """
        SELECT i.id,i.reference,i.customer_id,i.customer_name,i.seller_name,i.customer_tax_id,i.seller_tax_id,
               i.document_type,i.status,i.currency,i.tax_rate,i.service_on,i.invoice_on,i.due_on,
               i.due_on-i.invoice_on AS payment_terms_days,i.purchase_reference,i.notes,
               i.net_amount,i.tax_amount,i.total_amount,i.approved_at,i.issued_at,i.export_reference,i.exported_at,
               i.created_at,i.document_regime,i.seller_address,i.customer_address,i.customer_registered,i.tax_issue_on,
               source.reference AS source_reference,coalesce(source.tax_issue_on,source.invoice_on) AS source_issue_on,
               source.net_amount AS source_net_amount,credit.reference AS credit_reference
        FROM commercial_invoices i
        LEFT JOIN commercial_invoices source ON (source.tenant_id,source.branch_id,source.id)=(i.tenant_id,i.branch_id,i.credit_of)
        LEFT JOIN commercial_invoices credit ON (credit.tenant_id,credit.branch_id,credit.credit_of)=(i.tenant_id,i.branch_id,i.id)
        WHERE i.tenant_id=:tenant AND i.branch_id=:branch
        """;
    private static final String DELIVERED = """
        SELECT o.id AS order_id,o.reference AS order_reference,o.customer_id,c.name AS customer_name,c.code AS customer_code,
               o.customer_reference,o.pickup_location,o.delivery_location,o.rate AS order_rate,t.id AS trip_id,t.reference AS trip_reference,
               CAST(p.delivered_at AS date) AS service_on,p.condition AS pod_condition,p.signature AS pod_signature,
               o.quantity AS order_quantity,p.delivered_quantity,o.unit,o.cargo_description,c.billing_address,c.trn,c.credit_terms_days,
               j.id AS job_id,j.reference AS job_reference,j.delivery_order_reference,j.project_id,
               pr.reference AS project_reference,pr.name AS project_name,coalesce(pc.container_master_id,t.container_id) AS container_id,
               coalesce(pc.container_number,cm.code,t.container_code) AS container_code,
               coalesce(p.signature IN ('RECEIVER_SIGNED','DIGITAL_CONFIRMATION') OR p.file_name IS NOT NULL,false) AS proof_ready
        FROM transport_orders o
        JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.customer_id)
        JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(o.tenant_id,o.branch_id,o.trip_id)
        LEFT JOIN transport_pods p ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(o.tenant_id,o.branch_id,t.id,o.id)
        LEFT JOIN transport_project_jobs j ON (j.tenant_id,j.branch_id,j.order_id)=(o.tenant_id,o.branch_id,o.id) AND j.status<>'CANCELLED'
        LEFT JOIN transport_projects pr ON (pr.tenant_id,pr.branch_id,pr.id)=(j.tenant_id,j.branch_id,j.project_id)
        LEFT JOIN transport_project_containers pc ON (pc.tenant_id,pc.branch_id,pc.project_id,pc.id)=(j.tenant_id,j.branch_id,j.project_id,j.container_id)
        LEFT JOIN master_data_records cm ON (cm.tenant_id,cm.branch_id,cm.id)=(t.tenant_id,t.branch_id,t.container_id)
        WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.status IN ('DELIVERED','CLOSED')
            AND t.status IN ('DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED','CLOSED')
            AND (j.id IS NULL OR (j.status='COMPLETED' AND pr.status IN ('SCHEDULED','IN_PROGRESS','COMPLETED')))
            AND NOT EXISTS (SELECT 1 FROM commercial_invoice_orders a
                            WHERE (a.tenant_id,a.branch_id,a.order_id)=(o.tenant_id,o.branch_id,o.id) AND a.active)
        """;
    private static final BigDecimal POSITIVE_LIMIT = new BigDecimal("1000000000000000");
    private final CommercialBillingStore store;
    private final CommercialRatesService rates;
    private final CommercialMasterCodes codes;
    private final MasterCatalog catalog;
    private final com.tmsone.platform.settings.OperatingSettings operating;

    CommercialBillingService(CommercialBillingStore store, CommercialRatesService rates,
            com.tmsone.platform.settings.OperatingSettings operating,CommercialMasterCodes codes,MasterCatalog catalog) {
        this.store = store;
        this.rates = rates;
        this.operating = operating;
        this.codes = codes;
        this.catalog = catalog;
    }

    Map<String, Object> workspace(Scope scope) {
        var seller = operating.billingIdentity(scope.tenant());
        return Map.of("currency", scope.currency(), "countryCode", scope.countryCode(), "taxRate", scope.taxRate(), "businessDate", scope.today(),
            "paymentTermsDays",operating.defaults(scope.tenant(),scope.branch()).paymentTermsDays(),
            "sellerTaxId",seller.taxRegistration() == null ? "" : seller.taxRegistration(),
            "sellerAddress",seller.registeredAddress() == null ? "" : seller.registeredAddress(),
            "chargeCodes",codes.accessorials(scope.tenant(),scope.branch()),
            "invoices", store.rows(scope, INVOICE_SELECT + " ORDER BY i.created_at DESC LIMIT 500"),
            "delivered", store.rows(scope, DELIVERED + " ORDER BY p.delivered_at DESC NULLS LAST,o.reference LIMIT 500"));
    }

    Map<String, Object> details(Scope scope, UUID id) {
        var invoice = store.one(scope, "Invoice", INVOICE_SELECT + " AND i.id=:id", "id", id);
        var lines = store.rows(scope, """
                SELECT l.id,l.line_no,l.charge_code,l.description,l.pricing_basis,l.pricing_source,l.pricing_warning,l.quantity,l.unit_price,
                       l.charge_master_snapshot->>'name' AS charge_name,l.charge_master_snapshot->>'nameAr' AS charge_name_ar,
                       l.expected_amount,l.net_amount,l.tax_amount,l.tax_snapshot::text AS tax_snapshot,l.adjustment_reason,l.order_id,l.trip_id,l.service_on,
                       o.reference AS order_reference,t.reference AS trip_reference,c.code AS contract_code,p.condition AS pod_condition
                FROM commercial_invoice_lines l
                JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.id)=(l.tenant_id,l.branch_id,l.order_id)
                JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(l.tenant_id,l.branch_id,l.trip_id)
                LEFT JOIN commercial_contracts c ON (c.tenant_id,c.branch_id,c.id)=(l.tenant_id,l.branch_id,l.contract_id)
                LEFT JOIN transport_pods p ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(l.tenant_id,l.branch_id,l.trip_id,l.order_id)
                WHERE l.tenant_id=:tenant AND l.branch_id=:branch AND l.invoice_id=:id ORDER BY l.line_no
                """, "id", id);
        var tax = lines.stream().map(line -> {
            var snapshot = storedTax(line, decimal(invoice,"taxRate"));
            line.remove("taxSnapshot");
            snapshot.putOn(line);
            return snapshot;
        }).toList();
        return Map.of("invoice", invoice, "lines", lines, "taxComponents", InvoiceTax.totals(tax),
            "events", store.rows(scope, """
                SELECT e.action,e.notes,e.occurred_at,u.display_name AS actor
                FROM commercial_invoice_events e JOIN app_users u ON u.id=e.actor_id
                WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.invoice_id=:id ORDER BY e.occurred_at DESC,e.id
                """, "id", id));
    }

    Map<String, Object> preview(Scope scope, UUID orderId) {
        return preview(scope,orderId,null);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> preview(Scope scope, UUID orderId, BigDecimal fallback) {
        var order = availableOrder(scope, orderId, false);
        var quote = rates.quoteOrder(scope.tenant(), scope.branch(), orderId);
        BigDecimal rate = fallback == null ? scope.taxRate() : validRate(fallback);
        var lines = taxed(scope,generated(scope, order, quote),rate);
        var net = lines.stream().map(line -> line.line().net()).reduce(BigDecimal.ZERO,BigDecimal::add);
        var tax = lines.stream().map(line -> line.tax().amount()).reduce(BigDecimal.ZERO,BigDecimal::add);
        return Map.of("order", order, "lines", lines.stream().map(TaxedLine::preview).toList(), "currency", scope.currency(),
            "expectedNetAmount", net, "expectedTaxAmount", tax, "expectedTotalAmount", net.add(tax),
            "taxComponents",InvoiceTax.totals(lines.stream().map(TaxedLine::tax).toList()));
    }

    @Transactional(readOnly = true)
    public Map<String,Object> preview(Scope scope, CommercialBillingInputs.Invoice request) {
        var draft = prepare(scope,request,false,null);
        return Map.of("currency",scope.currency(),"lines",draft.lines().stream().map(TaxedLine::preview).toList(),
            "netAmount",draft.net(),"taxAmount",draft.tax(),"totalAmount",draft.total(),
            "taxComponents",InvoiceTax.totals(draft.lines().stream().map(TaxedLine::tax).toList()));
    }

    @Transactional
    public Map<String, Object> create(Scope scope, CommercialBillingInputs.Invoice request) {
        return createPrepared(scope, request, prepare(scope, request));
    }

    Prepared prepare(Scope scope, CommercialBillingInputs.Invoice request) {
        return prepare(scope,request,true,null);
    }

    Prepared prepare(Scope scope, CommercialBillingInputs.Invoice request, BillingSnapshot snapshot) {
        return prepare(scope,request,true,snapshot);
    }

    private Prepared prepare(Scope scope, CommercialBillingInputs.Invoice request, boolean lock, BillingSnapshot snapshot) {
        var ids = new HashSet<>(request.orderIds());
        if (ids.size() != request.orderIds().size()) throw invalid("Select an order only once");
        if (request.invoiceDate().isAfter(scope.today())) throw invalid("Invoice date cannot be in the future");
        // Lock in one order to serialize concurrent drafts involving the same delivered orders.
        var orders = ids.stream().sorted().map(id -> availableOrder(scope, id, lock)).toList();
        UUID customerId = (UUID) orders.getFirst().get("customerId");
        if (orders.stream().anyMatch(order -> !customerId.equals(order.get("customerId")))) {
            throw invalid("Select delivered orders for one customer per invoice");
        }
        LocalDate lastService = orders.stream().map(order -> (LocalDate) order.get("serviceOn")).max(LocalDate::compareTo).orElseThrow();
        if (request.invoiceDate().isBefore(lastService)) throw invalid("Invoice date must be on or after the last delivery");

        var charges = request.charges() == null ? List.<CommercialBillingInputs.Charge>of() : request.charges();
        if (charges.stream().anyMatch(charge -> !ids.contains(charge.orderId()))) throw invalid("Assign each extra charge to a selected order");
        var generated = new ArrayList<Line>();
        for (var order : orders) {
            UUID orderId = (UUID) order.get("orderId");
            var quote = rates.quoteOrder(scope.tenant(), scope.branch(), orderId);
            generated.addAll(generated(scope, order, quote));
            for (var extra : charges) {
                if (!orderId.equals(extra.orderId())) continue;
                codes.requireAccessorial(scope.tenant(),scope.branch(),extra.chargeCode());
                generated.add(line(order, quote, extra.chargeCode(), extra.description().strip(), "FIXED",
                    "ADDITIONAL_SERVICE", BigDecimal.ONE, extra.amount(), extra.amount()));
            }
        }
        BigDecimal taxRate = request.taxRate() == null ? scope.taxRate() : request.taxRate();
        var taxed = taxed(scope,generated,taxRate);
        var customer=orders.getFirst();
        var billing = snapshot == null ? resolveBilling(scope, request, customer, taxed, taxRate) : snapshot;
        TaxProfile profile = billing.profile();
        validateNewRegime(scope,profile);
        for (Line line : generated) checkAmount(line);
        profile.validateRate(taxRate);
        for (var line : taxed) profile.validateRate(line.tax().rate());
        BigDecimal net = generated.stream().map(Line::net).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal tax = taxed.stream().map(line -> line.tax().amount()).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (net.add(tax).abs().compareTo(POSITIVE_LIMIT) >= 0) throw invalid("The invoice exceeds the total amount limit");
        return new Prepared(orders, taxed, customerId, (String) customer.get("customerName"), lastService,
            profile, billing.paymentTermsDays(), taxRate, net, tax);
    }

    private BillingSnapshot resolveBilling(Scope scope, CommercialBillingInputs.Invoice request, Map<String,Object> customer,
            List<TaxedLine> lines, BigDecimal taxRate) {
        var seller = operating.billingIdentity(scope.tenant());
        String sellerTaxId = clean(request.sellerTaxId());
        if (sellerTaxId == null) sellerTaxId = clean(seller.taxRegistration());
        var taxable = lines.stream().anyMatch(line -> line.tax().rate().signum() > 0);
        var configured = lines.stream().anyMatch(line -> line.tax().categoryId() != null);
        String defaultRegime = "AE".equals(scope.countryCode())
            ? (taxable || configured ? "UAE_VAT" : TaxProfile.defaultRegime(taxRate, sellerTaxId))
            : (taxable || configured || taxRate.signum() != 0 || sellerTaxId != null ? "CONFIGURED_TAX" : "COMMERCIAL");
        String customerAddress = clean((String) customer.get("billingAddress"));
        String customerTaxId = clean((String) customer.get("trn"));
        var input = request.taxIdentity();
        TaxProfile profile;
        if (input == null || input.usesMasterDetails()) {
            String requestedCustomerId = clean(request.customerTaxId());
            String buyerId = requestedCustomerId == null ? customerTaxId : requestedCustomerId;
            profile = new TaxProfile(input == null ? defaultRegime : input.regime(), clean(seller.registeredAddress()),
                customerAddress, buyerId != null, sellerTaxId, buyerId);
        } else {
            profile = TaxProfile.convert(input, sellerTaxId, request.customerTaxId(), defaultRegime);
            if (!"COMMERCIAL".equals(profile.regime()) && profile.customerRegistered()) {
                profile = new TaxProfile(profile.regime(), profile.sellerAddress(),
                    profile.customerAddress() == null ? customerAddress : profile.customerAddress(), true, profile.sellerTaxId(),
                    profile.customerTaxId() == null ? customerTaxId : profile.customerTaxId());
            }
        }
        int paymentTerms = request.paymentTermsDays() != null ? request.paymentTermsDays() : customerPaymentTerms(scope, customer);
        return new BillingSnapshot(profile, paymentTerms);
    }

    private int customerPaymentTerms(Scope scope, Map<String,Object> customer) {
        return customer.get("creditTermsDays") instanceof Number terms ? terms.intValue()
            : operating.defaults(scope.tenant(),scope.branch()).paymentTermsDays();
    }

    Map<String, Object> createPrepared(Scope scope, CommercialBillingInputs.Invoice request, Prepared draft) {
        TaxProfile profile = draft.profile();
        UUID invoiceId = store.insert(scope, """
            INSERT INTO commercial_invoices(tenant_id,branch_id,customer_id,customer_name,seller_name,
                customer_tax_id,seller_tax_id,customer_address,seller_address,customer_registered,document_regime,
                currency,tax_rate,service_on,invoice_on,due_on,purchase_reference,notes,created_by)
            VALUES (:tenant,:branch,:customer,:customerName,:seller,
                :customerTax,:sellerTax,:customerAddress,:sellerAddress,:customerRegistered,:regime,
                :currency,:taxRate,:service,:invoiceOn,:due,:purchase,:notes,:actor) RETURNING id
            """, "customer", draft.customerId(), "customerName", draft.customerName(), "seller", scope.sellerName(),
            "customerTax", profile.customerTaxId(), "sellerTax", profile.sellerTaxId(), "customerAddress", profile.customerAddress(),
            "sellerAddress", profile.sellerAddress(), "customerRegistered", profile.customerRegistered(), "regime", profile.regime(),
            "currency", scope.currency(), "taxRate", draft.taxRate(), "service", draft.lastService(), "invoiceOn", request.invoiceDate(),
            "due", request.invoiceDate().plusDays(draft.paymentTerms()), "purchase", clean(request.purchaseReference()),
            "notes", clean(request.notes()));
        try {
            for (var order : draft.orders()) store.update(scope, """
                INSERT INTO commercial_invoice_orders(tenant_id,branch_id,invoice_id,order_id) VALUES (:tenant,:branch,:invoice,:orderId)
                """, "invoice", invoiceId, "orderId", order.get("orderId"));
        } catch (DuplicateKeyException duplicate) {
            throw conflict("At least one delivered order is already reserved on another invoice");
        }
        int number = 0;
        for (var line : draft.lines()) insertLine(scope, invoiceId, ++number, line);
        refreshTotals(scope, invoiceId);
        store.invoiceEvent(scope, invoiceId, "CREATED", null);
        return details(scope, invoiceId);
    }

    @Transactional
    public Map<String, Object> editTaxIdentity(Scope scope, UUID id, CommercialBillingInputs.TaxIdentity input) {
        var invoice = lock(scope, id);
        requireStatus(invoice, List.of("DRAFT"), "Return the invoice to draft before editing tax details");
        TaxProfile saved = TaxProfile.fromInvoice(invoice);
        TaxProfile profile = input.usesMasterDetails()
            ? new TaxProfile(input.regime(), saved.sellerAddress(), saved.customerAddress(), saved.customerRegistered(),
                saved.sellerTaxId(), saved.customerTaxId())
            : TaxProfile.convert(input, null, null, decimal(invoice,"taxRate"));
        if (!"CONFIGURED_TAX".equals(invoice.get("documentRegime"))) validateNewRegime(scope,profile);
        validateLineTax(scope,id,profile,decimal(invoice,"taxRate"));
        store.update(scope, """
            UPDATE commercial_invoices SET document_regime=:regime,seller_address=:saleAddress,customer_address=:buyAddress,
                customer_registered=:registered,seller_tax_id=:saleTax,customer_tax_id=:buyTax
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "id", id, "regime", profile.regime(), "saleAddress", profile.sellerAddress(), "buyAddress", profile.customerAddress(),
            "registered", profile.customerRegistered(), "saleTax", profile.sellerTaxId(), "buyTax", profile.customerTaxId());
        store.invoiceEvent(scope, id, "TAX_DETAILS_EDITED", null);
        return details(scope, id);
    }

    @Transactional
    public Map<String,Object> refreshBillingDetails(Scope scope, UUID id) {
        var invoice = lock(scope, id);
        requireStatus(invoice, List.of("DRAFT"), "Only draft invoices can refresh billing details");
        var customer = store.one(scope, "Customer", """
            SELECT billing_address,trn,credit_terms_days FROM transport_customers
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:customer
            """, "customer", invoice.get("customerId"));
        var seller = operating.billingIdentity(scope.tenant());
        String customerTaxId = clean((String) customer.get("trn"));
        store.update(scope, """
            UPDATE commercial_invoices SET seller_address=:sellerAddress,seller_tax_id=:sellerTaxId,
                customer_address=:customerAddress,customer_tax_id=:customerTaxId,customer_registered=:registered,
                due_on=invoice_on+CAST(:terms AS integer)
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "id", id, "sellerAddress", clean(seller.registeredAddress()), "sellerTaxId", clean(seller.taxRegistration()),
            "customerAddress", clean((String) customer.get("billingAddress")), "customerTaxId", customerTaxId,
            "registered", customerTaxId != null, "terms", customerPaymentTerms(scope, customer));
        store.invoiceEvent(scope, id, "BILLING_DETAILS_SYNCED", null);
        return details(scope, id);
    }

    @Transactional
    public Map<String, Object> adjust(Scope scope, UUID id, UUID lineId, CommercialBillingInputs.AdjustLine request) {
        var invoice = lock(scope, id);
        requireStatus(invoice, List.of("DRAFT"), "Only draft invoice lines can be adjusted");
        Map<String, Object> line = store.one(scope, "Invoice line", """
            SELECT line_no,net_amount,tax_amount,tax_snapshot::text AS tax_snapshot FROM commercial_invoice_lines
            WHERE tenant_id=:tenant AND branch_id=:branch AND invoice_id=:id AND id=:line
            """, "id", id, "line", lineId);
        BigDecimal value = money(request.netAmount());
        var tax = storedTax(line,decimal(invoice,"taxRate")).on(value);
        store.update(scope, """
            UPDATE commercial_invoice_lines SET net_amount=:net,tax_amount=:tax,adjustment_reason=:reason,tax_snapshot=CAST(:snapshot AS jsonb)
            WHERE tenant_id=:tenant AND branch_id=:branch AND invoice_id=:id AND id=:line
            """, "id", id, "line", lineId, "net", value, "tax", tax.amount(), "snapshot", JSON.writeValueAsString(tax),
            "reason", request.reason().strip());
        refreshTotals(scope, id);
        store.invoiceEvent(scope, id, "LINE_ADJUSTED", "Line " + line.get("lineNo") + " " + line.get("netAmount")
            + " → " + value + ". " + request.reason().strip());
        return details(scope, id);
    }

    @Transactional
    public Map<String, Object> action(Scope scope, UUID id, CommercialBillingInputs.InvoiceAction request) {
        var invoice = lock(scope, id);
        String status = (String) invoice.get("status");
        String action = request.action();
        String note = clean(request.notes());
        switch (action) {
            case "APPROVE" -> {
                requireStatus(invoice, List.of("DRAFT"), "Only draft invoices can be approved");
                checkIssue(scope,id,invoice);
                operating.validateApproval(scope.tenant(),scope.branch(),(UUID) invoice.get("createdBy"),scope.actor(),decimal(invoice,"netAmount"));
                if (note == null && deliveryException(scope, id)) {
                    throw invalid("Enter a review note for deliveries with a damage, shortage or partial-delivery exception");
                }
                store.update(scope, """
                    UPDATE commercial_invoices SET status='APPROVED',approved_at=now()
                    WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                    """, "id", id);
            }
            case "REOPEN" -> {
                requireStatus(invoice, List.of("APPROVED"), "Only an approved, unissued invoice can be reopened");
                change(scope, id, "DRAFT");
            }
            case "ISSUE" -> {
                requireStatus(invoice, List.of("APPROVED"), "Only approved invoices can be issued");
                TaxProfile profile = checkIssue(scope,id,invoice);
                store.update(scope, """
                    UPDATE commercial_invoices SET status='ISSUED',issued_at=now(),tax_issue_on=cast(:day as date),
                        document_regime=:regime,due_on=cast(:day as date) + (due_on-invoice_on),invoice_on=cast(:day as date)
                    WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                    """, "id", id, "day", scope.today(), "regime", profile.regime());
            }
            case "VOID" -> {
                requireStatus(invoice, List.of("DRAFT", "APPROVED"), "Void is available for invoices before issue");
                if (note == null) throw invalid("Enter the reason for voiding this invoice");
                change(scope, id, "VOID");
                releaseOrders(scope, id);
            }
            case "CREDIT" -> {
                requireStatus(invoice, List.of("ISSUED"), "Only an issued invoice can be credited");
                if (!"INVOICE".equals(invoice.get("documentType"))) throw conflict("A credit note cannot itself be credited");
                if (note == null) throw invalid("Enter the reason for crediting the invoice");
                TaxProfile profile = "LEGACY".equals(invoice.get("documentRegime")) && request.taxIdentity() != null
                    ? TaxProfile.convert(request.taxIdentity(), null, null, decimal(invoice,"taxRate")) : TaxProfile.fromInvoice(invoice);
                if (!"CONFIGURED_TAX".equals(invoice.get("documentRegime"))) validateNewRegime(scope,profile);
                profile.validate((String) invoice.get("currency"), decimal(invoice,"taxRate"));
                validateLineTax(scope,id,profile,decimal(invoice,"taxRate"));
                UUID credit = createCredit(scope, id, note, profile);
                releaseOrders(scope, id);
                store.invoiceEvent(scope, id, "CREDITED", note);
                store.invoiceEvent(scope, credit, "ISSUED", note);
                return details(scope, credit);
            }
            case "LINK_EXPORT" -> {
                if (!"ISSUED".equals(status)) throw conflict("Only issued documents can be linked to a handoff reference");
                String pr = clean(request.reference());
                if (pr == null) throw invalid("Enter an accounting handoff reference");
                if (invoice.get("exportReference") != null) throw conflict("This document already has an accounting handoff reference");
                store.update(scope, """
                    UPDATE commercial_invoices SET export_reference=:external,exported_at=now()
                    WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                    """, "id", id, "external", pr);
                note = pr;
            }
            default -> throw invalid("Unknown invoice action");
        }
        store.invoiceEvent(scope, id, action, note);
        return details(scope, id);
    }

    private UUID createCredit(Scope scope, UUID id, String note, TaxProfile profile) {
        UUID creditId;
        try {
            creditId = store.insert(scope, """
                INSERT INTO commercial_invoices(tenant_id,branch_id,customer_id,customer_name,seller_name,customer_tax_id,
                    seller_tax_id,customer_address,seller_address,customer_registered,document_regime,tax_issue_on,
                    document_type,credit_of,status,currency,tax_rate,service_on,invoice_on,due_on,purchase_reference,
                    notes,net_amount,tax_amount,total_amount,created_by,approved_at,issued_at)
                SELECT tenant_id,branch_id,customer_id,customer_name,seller_name,:buyTax,
                    :saleTax,:buyAddress,:saleAddress,:registered,:regime,:today,'CREDIT',id,'ISSUED',currency,tax_rate,service_on,
                    :today,:today,purchase_reference,
                    :reason,-net_amount,-tax_amount,-total_amount,:actor,now(),now()
                FROM commercial_invoices WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id RETURNING id
                """, "id", id, "today", scope.today(), "reason", note, "saleTax", profile.sellerTaxId(), "buyTax", profile.customerTaxId(),
                "saleAddress", profile.sellerAddress(), "buyAddress", profile.customerAddress(),
                "registered", profile.customerRegistered(), "regime", profile.regime());
        } catch (DuplicateKeyException duplicate) {
            throw conflict("A full credit note has already been issued for this invoice");
        }
        store.update(scope, """
            INSERT INTO commercial_invoice_lines(tenant_id,branch_id,invoice_id,trip_id,order_id,contract_id,rate_version_id,
                line_no,service_on,charge_code,description,pricing_basis,pricing_source,pricing_warning,quantity,unit_price,expected_amount,
                net_amount,tax_amount,adjustment_reason,charge_master_snapshot,tax_snapshot)
            SELECT tenant_id,branch_id,:credit,trip_id,order_id,contract_id,rate_version_id,line_no,service_on,charge_code,description,
                pricing_basis,pricing_source,pricing_warning,quantity,unit_price,-expected_amount,-net_amount,-tax_amount,:reason,charge_master_snapshot,
                CASE WHEN tax_snapshot IS NULL THEN NULL ELSE jsonb_set(tax_snapshot,'{components}',(
                    SELECT jsonb_agg(jsonb_set(item,'{amount}',to_jsonb(-(item->>'amount')::numeric)) ORDER BY position)
                    FROM jsonb_array_elements(tax_snapshot->'components') WITH ORDINALITY AS component(item,position)
                )) END
            FROM commercial_invoice_lines WHERE tenant_id=:tenant AND branch_id=:branch AND invoice_id=:id
            """, "id", id, "credit", creditId, "reason", note.length() > 500 ? note.substring(0, 500) : note);
        return creditId;
    }

    private TaxProfile checkIssue(Scope scope, UUID id, Map<String,Object> invoice) {
        TaxProfile profile = TaxProfile.fromInvoice(invoice);
        profile.validate((String) invoice.get("currency"), decimal(invoice,"taxRate"));
        validateLineTax(scope,id,profile,decimal(invoice,"taxRate"));
        if (!store.rows(scope, """
            SELECT id FROM commercial_invoice_lines WHERE tenant_id=:tenant AND branch_id=:branch AND invoice_id=:id
                AND pricing_warning='DELIVERED_QUANTITY_REQUIRED' AND adjustment_reason IS NULL LIMIT 1
            """, "id", id).isEmpty()) {
            throw invalid("Review the delivered quantity and enter an agreed charge with its supporting measurement before approval");
        }
        if ("UAE_VAT".equals(profile.regime())) {
            var months = store.one(scope, "Invoice supply dates", """
                SELECT count(DISTINCT date_trunc('month',service_on::timestamp)) AS months
                FROM commercial_invoice_lines WHERE tenant_id=:tenant AND branch_id=:branch AND invoice_id=:id
                """, "id", id);
            if (((Number) months.get("months")).longValue() > 1) {
                throw invalid("Use a separate tax invoice for each calendar month of supply");
            }
        }
        return profile;
    }

    private void validateLineTax(Scope scope, UUID id, TaxProfile profile, BigDecimal fallback) {
        profile.validateRate(fallback);
        store.rows(scope, """
            SELECT net_amount,tax_amount,tax_snapshot::text AS tax_snapshot FROM commercial_invoice_lines
            WHERE tenant_id=:tenant AND branch_id=:branch AND invoice_id=:id
            ""","id",id).forEach(line -> profile.validateRate(storedTax(line,fallback).rate()));
    }

    private static void validateNewRegime(Scope scope, TaxProfile profile) {
        if ("AE".equals(scope.countryCode()) && "CONFIGURED_TAX".equals(profile.regime())) {
            throw invalid("Choose UAE VAT or a commercial invoice without tax for this organisation");
        }
    }

    private boolean deliveryException(Scope scope, UUID invoiceId) {
        return !store.rows(scope, """
            SELECT p.order_id FROM commercial_invoice_lines l
            JOIN transport_pods p ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(l.tenant_id,l.branch_id,l.trip_id,l.order_id)
            WHERE l.tenant_id=:tenant AND l.branch_id=:branch AND l.invoice_id=:id AND p.condition <> 'GOOD' LIMIT 1
            """, "id", invoiceId).isEmpty();
    }

    private Map<String, Object> availableOrder(Scope scope, UUID orderId, boolean lock) {
        if (lock) store.one(scope, "Transport order", """
            SELECT id FROM transport_orders WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id FOR UPDATE
            """, "id", orderId);
        var candidate = store.rows(scope, DELIVERED + " AND o.id=:id", "id", orderId);
        if (candidate.isEmpty()) throw conflict("Order is unavailable for billing or already reserved on an invoice");
        var order = candidate.getFirst();
        if (!Boolean.TRUE.equals(order.get("proofReady"))) throw conflict("Attach delivery proof before billing " + order.get("orderReference"));
        return order;
    }

    private List<Line> generated(Scope scope, Map<String, Object> order, CommercialRateQuote quote) {
        if (order.get("jobId") instanceof UUID jobId) {
            var projectLines = projectPrices(scope, order, jobId);
            if (!projectLines.isEmpty()) return projectLines;
        }
        var result = new ArrayList<Line>();
        BigDecimal quantity = quote.quantity() == null || quote.quantity().signum() <= 0 ? BigDecimal.ONE : quote.quantity();
        result.add(line(order, quote, "BASE", "Transport service", quote.basis(), quote.source(), quantity, quote.unitRate(), quote.baseAmount()));
        if (quote.fuelSurcharge().signum() > 0) {
            result.add(line(order, quote, "FUEL_SURCHARGE", "Contract fuel surcharge", "FIXED",
                quote.source(), BigDecimal.ONE, quote.fuelSurcharge(), quote.fuelSurcharge()));
        }
        for (var item : quote.accessorials()) {
            String description=codes.charge(scope.tenant(),scope.branch(),item.code())
                .map(com.tmsone.platform.master.MasterCatalog.Entry::name).orElse(item.code());
            if (item.amount().signum() > 0) result.add(line(order, quote, item.code(), description,
                "FIXED", quote.source(), BigDecimal.ONE, item.amount(), item.amount()));
        }
        return result;
    }

    private List<Line> projectPrices(Scope scope, Map<String, Object> order, UUID jobId) {
        var materials = store.rows(scope, """
            SELECT m.value->>'description' AS material_name,(t.value->>'sellingTotal')::numeric AS selling_total,
                (m.value->'charges')::text AS charges,org.money_decimals
            FROM transport_project_jobs j
            JOIN tenants org ON org.id=j.tenant_id
            CROSS JOIN LATERAL jsonb_array_elements(j.details->'materials') WITH ORDINALITY m(value,position)
            JOIN LATERAL jsonb_array_elements(j.totals->'materialTotals') t(value)
                ON t.value->>'materialLineId'=m.value->>'id'
            WHERE j.tenant_id=:tenant AND j.branch_id=:branch AND j.id=:id AND j.status='COMPLETED'
            ORDER BY m.position
            """, "id", jobId);
        if (materials.isEmpty()) return List.of();
        var categoryLinked = new HashMap<String,Boolean>();
        return materials.stream().flatMap(material -> {
            String description = clean((String) material.get("materialName"));
            if (description == null) description = (String) order.get("cargoDescription");
            if (description == null) description = "Project transport service";
            if (description.length() > 240) description = description.substring(0, 240);
            String encoded = (String) material.get("charges");
            var charges = encoded == null || "null".equals(encoded) ? new ProjectCharge[0] : JSON.readValue(encoded,ProjectCharge[].class);
            var total = money(decimal(material,"sellingTotal"));
            boolean split = categoryLinked.computeIfAbsent("BASE",code -> hasCategory(scope,code));
            for (var charge : charges) {
                if (charge.chargeCode()!=null && categoryLinked.computeIfAbsent(charge.chargeCode(),code -> hasCategory(scope,code))) split = true;
            }
            if (!split || charges.length==0) return java.util.stream.Stream.of(projectLine(order,"BASE",description,BigDecimal.ONE,total,total));

            int decimals = ((Number) material.get("moneyDecimals")).intValue();
            var parts = new ArrayList<Line>();
            BigDecimal rawExtra = BigDecimal.ZERO;
            BigDecimal extra = BigDecimal.ZERO;
            for (var charge : charges) {
                if (charge.chargeCode()==null || charge.sellUnitPrice()==null || charge.sellUnitPrice().signum()==0) continue;
                BigDecimal quantity = charge.quantity()==null ? BigDecimal.ONE : charge.quantity();
                rawExtra = rawExtra.add(charge.sellUnitPrice().multiply(quantity).setScale(decimals,java.math.RoundingMode.HALF_UP));
                BigDecimal rounded = money(rawExtra);
                BigDecimal amount = rounded.subtract(extra);
                extra = rounded;
                String chargeName = clean(charge.description());
                parts.add(projectLine(order,charge.chargeCode(),chargeName==null ? charge.chargeCode() : chargeName,
                    quantity,charge.sellUnitPrice(),amount));
            }
            BigDecimal base = total.subtract(extra);
            if (base.signum()<0) throw invalid("Review the project material and charge totals before invoicing");
            parts.addFirst(projectLine(order,"BASE",description,BigDecimal.ONE,base,base));
            return parts.stream();
        }).toList();
    }

    private boolean hasCategory(Scope scope, String code) {
        return codes.charge(scope.tenant(),scope.branch(),code)
            .map(entry -> clean(entry.details().path("taxCategoryId").asText(null))!=null).orElse(false);
    }

    private static Line projectLine(Map<String,Object> order, String code, String description, BigDecimal quantity,
                                    BigDecimal rate, BigDecimal amount) {
        return new Line((UUID) order.get("orderId"),(UUID) order.get("tripId"),(LocalDate) order.get("serviceOn"),
            null,null,code,description,"FIXED","PROJECT_JOB",null,quantity,rate,amount);
    }

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    private record ProjectCharge(String chargeCode,String description,BigDecimal quantity,BigDecimal sellUnitPrice) { }

    private static Line line(Map<String, Object> order, CommercialRateQuote quote, String code, String description, String basis,
            String source, BigDecimal quantity, BigDecimal rate, BigDecimal value) {
        return new Line((UUID) order.get("orderId"), (UUID) order.get("tripId"), (LocalDate) order.get("serviceOn"), quote.contractId(),
            quote.rateVersionId(), code, description, basis == null ? "FIXED" : basis, source,
            "BASE".equals(code) ? quote.warning() : null, quantity, rate, money(value));
    }

    private static void checkAmount(Line line) {
        if (line.unitPrice().abs().compareTo(POSITIVE_LIMIT) >= 0 || line.net().abs().compareTo(POSITIVE_LIMIT) >= 0) {
            throw invalid("A quoted amount exceeds the invoice limit");
        }
    }

    private List<TaxedLine> taxed(Scope scope, List<Line> lines, BigDecimal fallback) {
        var rates = new HashMap<String,TaxAssignment>();
        var categories = new HashMap<UUID,MasterCatalog.TaxCategory>();
        return lines.stream().map(line -> {
            var assignment = rates.computeIfAbsent(line.chargeCode(),code -> {
                var charge = codes.charge(scope.tenant(),scope.branch(),code).orElse(null);
                if (charge == null) return new TaxAssignment(null,null);
                var details = charge.details();
                String linkedId = clean(details.path("taxCategoryId").asText(null));
                String snapshot = JSON.createObjectNode().put("id",charge.id().toString()).put("version",charge.version())
                    .put("code",charge.code()).put("name",charge.name()).put("nameAr",charge.nameAr())
                    .put("basis",details.path("basis").asText()).put("unit",details.path("unit").asText())
                    .put("taxCategory",details.path("taxCategory").asText()).toString();
                MasterCatalog.TaxCategory category = linkedId == null ? null
                    : categories.computeIfAbsent(UUID.fromString(linkedId),id -> catalog.taxCategory(scope.tenant(),scope.branch(),id));
                return new TaxAssignment(snapshot,category);
            });
            var tax = assignment.category() == null ? InvoiceTax.fallback(fallback,BigDecimal.ZERO).on(line.net())
                : InvoiceTax.fromCategory(assignment.category(),line.net());
            return new TaxedLine(line,tax,assignment.chargeMaster());
        }).toList();
    }

    private static InvoiceTax storedTax(Map<String,Object> line, BigDecimal fallback) {
        return line.get("taxSnapshot") instanceof String snapshot ? JSON.readValue(snapshot,InvoiceTax.class)
            : InvoiceTax.fallback(fallback,decimal(line,"taxAmount"));
    }

    private void insertLine(Scope scope, UUID invoiceId, int number, TaxedLine taxed) {
        var line = taxed.line();
        checkAmount(line);
        store.update(scope, """
            INSERT INTO commercial_invoice_lines(tenant_id,branch_id,invoice_id,trip_id,order_id,contract_id,rate_version_id,
                line_no,service_on,charge_code,description,pricing_basis,pricing_source,pricing_warning,quantity,unit_price,expected_amount,net_amount,tax_amount,charge_master_snapshot,tax_snapshot)
            VALUES (:tenant,:branch,:invoice,:trip,:orderId,:contract,:rateVersion,:number,:service,:code,:description,:basis,:source,:warning,
                :quantity,:unit,:net,:net,:tax,CAST(:chargeMaster AS jsonb),CAST(:snapshot AS jsonb))
            """, "invoice", invoiceId, "trip", line.tripId(), "orderId", line.orderId(), "contract", line.contractId(),
            "rateVersion", line.rateVersionId(), "number", number, "service", line.serviceOn(), "code", line.chargeCode(),
            "description", line.description(), "basis", line.pricingBasis(), "source", line.pricingSource(),
            "warning", line.pricingWarning(), "quantity", line.quantity(),
            "unit", line.unitPrice(), "net", line.net(), "tax", taxed.tax().amount(),
            "chargeMaster", taxed.chargeMaster(), "snapshot", JSON.writeValueAsString(taxed.tax()));
    }

    private void refreshTotals(Scope scope, UUID invoiceId) {
        var sums = store.one(scope, "Invoice totals", """
            SELECT coalesce(sum(net_amount),0) AS net,coalesce(sum(tax_amount),0) AS tax
            FROM commercial_invoice_lines WHERE tenant_id=:tenant AND branch_id=:branch AND invoice_id=:id
            """, "id", invoiceId);
        BigDecimal total = decimal(sums, "net").add(decimal(sums, "tax"));
        if (total.abs().compareTo(POSITIVE_LIMIT) >= 0) throw invalid("The invoice exceeds the total amount limit");
        store.update(scope, """
            UPDATE commercial_invoices SET net_amount=:net,tax_amount=:tax,total_amount=:total
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "id", invoiceId, "net", sums.get("net"), "tax", sums.get("tax"), "total", total);
    }

    private Map<String, Object> lock(Scope scope, UUID id) {
        return store.one(scope, "Invoice", """
            SELECT status,currency,tax_rate,document_type,export_reference,created_by,net_amount,customer_id,
                   document_regime,seller_address,customer_address,customer_registered,seller_tax_id,customer_tax_id
            FROM commercial_invoices
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id FOR UPDATE
            """, "id", id);
    }

    private void change(Scope scope, UUID id, String status) {
        store.update(scope, """
            UPDATE commercial_invoices SET status=:status,approved_at=NULL
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "id", id, "status", status);
    }

    private void releaseOrders(Scope scope, UUID id) {
        store.update(scope, """
            UPDATE commercial_invoice_orders SET active=false WHERE tenant_id=:tenant AND branch_id=:branch AND invoice_id=:id
            """, "id", id);
    }

    private static void requireStatus(Map<String, Object> invoice, List<String> allowed, String message) {
        if (!allowed.contains(invoice.get("status"))) throw conflict(message);
    }

    private static BigDecimal validRate(BigDecimal rate) {
        if (rate.signum()<0 || rate.compareTo(BigDecimal.valueOf(100))>0 || rate.stripTrailingZeros().scale()>4) {
            throw invalid("Enter a tax percentage between 0 and 100 with up to four decimal places");
        }
        return rate;
    }

    record Line(UUID orderId, UUID tripId, LocalDate serviceOn, UUID contractId, UUID rateVersionId,
                String chargeCode, String description, String pricingBasis, String pricingSource, String pricingWarning,
                BigDecimal quantity, BigDecimal unitPrice, BigDecimal net) { }

    private record TaxAssignment(String chargeMaster, MasterCatalog.TaxCategory category) { }

    record TaxedLine(Line line, InvoiceTax tax, String chargeMaster) {
        Map<String,Object> preview() {
            var result = new LinkedHashMap<String,Object>();
            result.put("orderId",line.orderId());
            result.put("tripId",line.tripId());
            result.put("serviceOn",line.serviceOn());
            result.put("contractId",line.contractId());
            result.put("rateVersionId",line.rateVersionId());
            result.put("chargeCode",line.chargeCode());
            result.put("description",line.description());
            result.put("pricingBasis",line.pricingBasis());
            result.put("pricingSource",line.pricingSource());
            result.put("pricingWarning",line.pricingWarning());
            result.put("quantity",line.quantity());
            result.put("unitPrice",line.unitPrice());
            result.put("net",line.net());
            result.put("netAmount",line.net());
            tax.putOn(result);
            return result;
        }
    }

    record Prepared(List<Map<String, Object>> orders, List<TaxedLine> lines, UUID customerId, String customerName,
                    LocalDate lastService, TaxProfile profile, int paymentTerms, BigDecimal taxRate,
                    BigDecimal net, BigDecimal tax) {
        BigDecimal total() { return net.add(tax); }
        BillingSnapshot billingSnapshot() { return new BillingSnapshot(profile, paymentTerms); }
    }

    record BillingSnapshot(TaxProfile profile, int paymentTermsDays) { }
}
