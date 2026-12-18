package com.tmsone.platform.fleet;

import com.tmsone.platform.documents.DocumentDesignerService;
import com.tmsone.platform.documents.DocumentType;
import com.tmsone.platform.iam.CurrentUser;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/fleet-care")
class FleetCarePdfController {
    private final FleetPrintSource printSource;
    private final DocumentDesignerService documentDesigner;

    FleetCarePdfController(FleetPrintSource printSource, DocumentDesignerService documentDesigner) {
        this.printSource = printSource;
        this.documentDesigner = documentDesigner;
    }

    @GetMapping("/workshop/jobs/{id}/pdf")
    ResponseEntity<byte[]> jobCard(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id, @RequestParam(defaultValue = "en") String locale) {
        return download(user, tenantId, branchId, DocumentType.JOB_CARD, id, locale);
    }

    @GetMapping("/parts/receipts/{id}/pdf")
    ResponseEntity<byte[]> receipt(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id, @RequestParam(defaultValue = "en") String locale) {
        return download(user, tenantId, branchId, DocumentType.GOODS_RECEIPT, id, locale);
    }

    @GetMapping("/parts/purchase-requests/{id}/pdf")
    ResponseEntity<byte[]> purchaseRequest(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id, @RequestParam(defaultValue = "en") String locale) {
        return download(user, tenantId, branchId, DocumentType.PURCHASE_REQUEST, id, locale);
    }

    @GetMapping("/parts/purchase-requests/{id}/po.pdf")
    ResponseEntity<byte[]> purchaseOrder(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id, @RequestParam(defaultValue = "en") String locale) {
        return download(user, tenantId, branchId, DocumentType.PURCHASE_ORDER, id, locale);
    }

    private ResponseEntity<byte[]> download(CurrentUser user, UUID tenant, UUID branch, DocumentType type, UUID id, String locale) {
        var print = printSource.read(user, tenant, branch, type, id, "ar".equals(locale));
        return documentDesigner.download(tenant, branch, type, print.customerId(), print.document(), print.values(), print.filename());
    }
}
