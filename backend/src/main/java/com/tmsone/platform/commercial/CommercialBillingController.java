package com.tmsone.platform.commercial;

import com.tmsone.platform.documents.DocumentDesignerService;
import com.tmsone.platform.documents.DocumentType;
import com.tmsone.platform.iam.CurrentUser;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/commercial")
class CommercialBillingController {
    private final CommercialBillingStore store;
    private final CommercialBillingService billing;
    private final CommercialSettlementService settlements;
    private final CommercialBillingPdf printSource;
    private final DocumentDesignerService documentDesigner;

    CommercialBillingController(CommercialBillingStore store, CommercialBillingService billing, CommercialSettlementService settlements,
            CommercialBillingPdf printSource, DocumentDesignerService documentDesigner) {
        this.store = store;
        this.billing = billing;
        this.settlements = settlements;
        this.printSource = printSource;
        this.documentDesigner = documentDesigner;
    }

    @GetMapping("/billing")
    public Map<String, Object> billingWork(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        return billing.workspace(store.scope(actor, tenantId, branchId, "view"));
    }

    @GetMapping("/billing/orders/{orderId}/preview")
    public Map<String, Object> preview(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
                                     @PathVariable UUID branchId, @PathVariable UUID orderId,
                                     @RequestParam(required = false) BigDecimal taxRate) {
        return billing.preview(store.scope(actor, tenantId, branchId, "view"), orderId,taxRate);
    }

    @PostMapping("/billing/invoices/preview")
    public Map<String,Object> previewInvoice(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody CommercialBillingInputs.Invoice request) {
        return billing.preview(store.scope(actor,tenantId,branchId,"create"),request);
    }

    @PostMapping("/billing/invoices")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createInvoice(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody CommercialBillingInputs.Invoice request) {
        return billing.create(store.scope(actor, tenantId, branchId, "create"), request);
    }

    @GetMapping("/billing/invoices/{id}")
    public Map<String, Object> invoiceDetails(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id) {
        return billing.details(store.scope(actor, tenantId, branchId, "view"), id);
    }

    @PutMapping("/billing/invoices/{id}/lines/{lineId}")
    public Map<String, Object> adjustInvoice(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id, @PathVariable UUID lineId,
            @Valid @RequestBody CommercialBillingInputs.AdjustLine request) {
        return billing.adjust(store.scope(actor, tenantId, branchId, "update"), id, lineId, request);
    }

    @PutMapping("/billing/invoices/{id}/tax-details")
    public Map<String, Object> invoiceTaxDetails(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id, @Valid @RequestBody CommercialBillingInputs.TaxIdentity request) {
        return billing.editTaxIdentity(store.scope(actor, tenantId, branchId, "update"), id, request);
    }

    @PostMapping("/billing/invoices/{id}/refresh-billing-details")
    public Map<String,Object> refreshBillingDetails(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id) {
        return billing.refreshBillingDetails(store.scope(actor, tenantId, branchId, "update"), id);
    }

    @PostMapping("/billing/invoices/{id}/actions")
    public Map<String, Object> invoiceAction(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id, @Valid @RequestBody CommercialBillingInputs.InvoiceAction request) {
        String permission = switch (request.action()) {
            case "APPROVE" -> "approve";
            case "ISSUE" -> "post";
            case "CREDIT" -> "reverse";
            case "LINK_EXPORT" -> "export";
            default -> "update";
        };
        return billing.action(store.scope(actor, tenantId, branchId, permission), id, request);
    }

    @GetMapping("/billing/invoices/{id}/pdf")
    public ResponseEntity<byte[]> invoicePdf(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id, @RequestParam(defaultValue = "en") String locale) {
        var details = billing.details(store.scope(actor, tenantId, branchId, "export"), id);
        var record = CommercialBillingPdf.invoiceRecord(details, "ar".equals(locale));
        return documentDesigner.download(tenantId, branchId, CommercialBillingPdf.invoiceType(record), record.customerId(),
            record.document(), record.values(), record.filename());
    }

    @GetMapping("/billing/invoices/{id}/print")
    public ResponseEntity<String> printInvoice(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id, @RequestParam(defaultValue = "en") String locale) {
        var details = billing.details(store.scope(actor, tenantId, branchId, "export"), id);
        var record = CommercialBillingPdf.invoiceRecord(details, "ar".equals(locale));
        var print = documentDesigner.format(tenantId, branchId, CommercialBillingPdf.invoiceType(record), record.customerId(),
            record.document(), record.values());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
            .header("Content-Security-Policy", "default-src 'none'; img-src data:; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
            .body(print.html());
    }

    @GetMapping("/settlements")
    public Map<String, Object> settlementWork(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        return settlements.workspace(store.scope(actor, tenantId, branchId, "view"));
    }

    @GetMapping("/settlements/trips/{tripId}/payees")
    public Map<String,Object> settlementPayees(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId) {
        return settlements.payees(store.scope(actor,tenantId,branchId,"view"),tripId);
    }

    @PostMapping("/settlements")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createSettlement(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody CommercialBillingInputs.Settlement request) {
        return settlements.create(store.scope(actor, tenantId, branchId, "create"), request);
    }

    @GetMapping("/settlements/{id}")
    public Map<String, Object> settlementDetails(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id) {
        return settlements.details(store.scope(actor, tenantId, branchId, "view"), id);
    }

    @PostMapping("/settlements/{id}/actions")
    public Map<String, Object> settlementAction(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id, @Valid @RequestBody CommercialBillingInputs.SettlementAction request) {
        String permission = switch (request.action()) {
            case "APPROVE" -> "approve";
            case "SETTLE" -> "post";
            case "LINK_EXPORT" -> "export";
            default -> "update";
        };
        return settlements.action(store.scope(actor, tenantId, branchId, permission), id, request);
    }

    @GetMapping("/settlements/{id}/pdf")
    public ResponseEntity<byte[]> settlementPdf(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id, @RequestParam(defaultValue = "en") String locale) {
        var record = printSource.read(actor, tenantId, branchId, DocumentType.SETTLEMENT, id, "ar".equals(locale));
        return documentDesigner.download(tenantId, branchId, DocumentType.SETTLEMENT, record.customerId(),
            record.document(), record.values(), record.filename());
    }

    @GetMapping("/settlements/{id}/export")
    public ResponseEntity<String> exportSettlement(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id) {
        var details = settlements.details(store.scope(actor, tenantId, branchId, "export"), id);
        var export = CommercialBillingDocuments.settlement(details);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(export.filename()).build().toString())
            .body(export.content());
    }
}
