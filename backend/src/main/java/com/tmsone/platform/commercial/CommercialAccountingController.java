package com.tmsone.platform.commercial;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/commercial/accounting-mappings")
class CommercialAccountingController {
    private final TenantAccess access;
    private final CommercialAccountingMappings mappings;

    CommercialAccountingController(TenantAccess access, CommercialAccountingMappings mappings) {
        this.access = access;
        this.mappings = mappings;
    }

    @GetMapping
    CommercialAccountingMappings.Workspace workspace(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @RequestParam(required=false) String provider, @RequestParam(required=false) String destination) {
        access.requireBranchPermission(user,tenantId,branchId,"finance.view");
        return mappings.workspace(tenantId,branchId,provider,destination);
    }

    @PutMapping
    CommercialAccountingMappings.Check save(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId, @Valid @RequestBody CommercialAccountingMappings.Input input) {
        access.requireBranchPermission(user,tenantId,branchId,"finance.configure");
        return mappings.save(tenantId,branchId,user.id(),input);
    }

    @GetMapping("/source-choices")
    Map<String,CommercialAccountingMappings.SourceGroup> sources(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId, @RequestParam String documentType) {
        access.requireBranchPermission(user,tenantId,branchId,"finance.configure");
        return mappings.sourceChoices(tenantId,branchId,documentType);
    }

    @PostMapping(path="/imports/preview",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    CommercialAccountingMappings.Check preview(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId, @RequestParam MultipartFile file) {
        access.requireBranchPermission(user,tenantId,branchId,"finance.configure");
        return mappings.preview(tenantId,branchId,file);
    }

    @PostMapping(path="/imports",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    CommercialAccountingMappings.Check importRows(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId, @RequestParam MultipartFile file) {
        access.requireBranchPermission(user,tenantId,branchId,"finance.configure");
        return mappings.importRows(tenantId,branchId,user.id(),file);
    }

    @PostMapping("/validate-export")
    CommercialAccountingMappings.ExportCheck validateExport(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId, @Valid @RequestBody CommercialAccountingMappings.ExportInput input) {
        access.requireBranchPermission(user,tenantId,branchId,"finance.view");
        return mappings.validateExport(tenantId,branchId,input);
    }
}
