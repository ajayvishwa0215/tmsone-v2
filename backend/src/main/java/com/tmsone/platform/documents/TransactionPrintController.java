package com.tmsone.platform.documents;

import com.tmsone.platform.iam.CurrentUser;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/digital/transaction-print/{type}/{recordId}")
class TransactionPrintController {
    private final DocumentDesignerService designer;

    TransactionPrintController(DocumentDesignerService designer) {
        this.designer = designer;
    }

    @GetMapping("/templates")
    ResponseEntity<DocumentDesignerService.TransactionTemplates> templates(@AuthenticationPrincipal CurrentUser actor,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,@PathVariable DocumentType type,@PathVariable UUID recordId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(designer.transactionTemplates(actor,tenantId,branchId,type,recordId));
    }

    @GetMapping("/pdf")
    ResponseEntity<byte[]> pdf(@AuthenticationPrincipal CurrentUser actor,@PathVariable UUID tenantId,
            @PathVariable UUID branchId,@PathVariable DocumentType type,@PathVariable UUID recordId,
            @RequestParam(required=false) UUID templateId,@RequestParam(defaultValue="en") String locale,
            @RequestParam(defaultValue="false") boolean inline) {
        return designer.transactionPdf(actor,tenantId,branchId,type,recordId,templateId,
            DocumentDesignerController.arabicLocale(locale),inline);
    }
}
