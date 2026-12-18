package com.tmsone.platform.documents;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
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
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/digital/document-designer")
class DocumentDesignerController {
    private final TenantAccess access;
    private final DocumentDesignerService designer;

    DocumentDesignerController(TenantAccess access, DocumentDesignerService designer) {
        this.access = access;
        this.designer = designer;
    }

    @GetMapping
    Workspace workspace(@AuthenticationPrincipal CurrentUser actor,@PathVariable UUID tenantId,@PathVariable UUID branchId) {
        requireEditor(actor,tenantId,branchId);
        var grants = access.grantsFor(actor,tenantId);
        boolean canPublish = grants.permissionKeys().contains("digital.approve");
        boolean canSetPrintDefaults = canPublish && grants.canManageIam();
        var printDefaults = canSetPrintDefaults ? designer.printDefaults(tenantId) : new TenantPrintDefaults.Settings(Map.of(),Map.of());
        return new Workspace(designer.types(),designer.templates(tenantId,branchId),canPublish,canSetPrintDefaults,
            printDefaults.selections(),printDefaults.names());
    }

    @PutMapping("/print-defaults/{type}")
    Map<DocumentType,UUID> setPrintDefault(@AuthenticationPrincipal CurrentUser actor,@PathVariable UUID tenantId,
            @PathVariable UUID branchId,@PathVariable DocumentType type,@RequestBody PrintDefault request) {
        access.requireIamManager(actor,tenantId);
        requirePublisher(actor,tenantId,branchId);
        return designer.setPrintDefault(actor,tenantId,branchId,type,request.templateId());
    }

    @GetMapping("/records")
    List<DocumentSource.RecordChoice> records(@AuthenticationPrincipal CurrentUser actor,@PathVariable UUID tenantId,
            @PathVariable UUID branchId,@RequestParam DocumentType type,@RequestParam(defaultValue="") String q) {
        requireEditor(actor,tenantId,branchId);
        return designer.records(actor,tenantId,branchId,type,q);
    }

    @GetMapping("/customers")
    List<DocumentSource.RecordChoice> customers(@AuthenticationPrincipal CurrentUser actor,@PathVariable UUID tenantId,
            @PathVariable UUID branchId,@RequestParam(defaultValue="") String q) {
        requireEditor(actor,tenantId,branchId);
        return designer.customers(tenantId,branchId,q);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    DocumentDesignerService.Template create(@AuthenticationPrincipal CurrentUser actor,@PathVariable UUID tenantId,
            @PathVariable UUID branchId,@RequestBody Create request) {
        requireEditor(actor,tenantId,branchId);
        return designer.create(actor,tenantId,branchId,request.type(),request.name(),request.customerId(),request.layout());
    }

    @PutMapping("/{id}")
    DocumentDesignerService.Template update(@AuthenticationPrincipal CurrentUser actor,@PathVariable UUID tenantId,
            @PathVariable UUID branchId,@PathVariable UUID id,@RequestBody Edit request) {
        requireEditor(actor,tenantId,branchId);
        return designer.update(actor,tenantId,branchId,id,request.name(),request.version(),request.layout());
    }

    @PostMapping("/{id}/copy")
    @ResponseStatus(HttpStatus.CREATED)
    DocumentDesignerService.Template copy(@AuthenticationPrincipal CurrentUser actor,@PathVariable UUID tenantId,
            @PathVariable UUID branchId,@PathVariable UUID id,@RequestBody Edit request) {
        requireEditor(actor,tenantId,branchId);
        return designer.copy(actor,tenantId,branchId,id,request.name(),request.version(),request.layout());
    }

    @GetMapping("/{id}/pdf")
    ResponseEntity<byte[]> downloadPublished(@AuthenticationPrincipal CurrentUser actor,@PathVariable UUID tenantId,
            @PathVariable UUID branchId,@PathVariable UUID id,@RequestParam UUID recordId,@RequestParam String locale) {
        requireEditor(actor,tenantId,branchId);
        return designer.downloadPublished(actor,tenantId,branchId,id,recordId,arabicLocale(locale));
    }

    @PostMapping("/{id}/publish")
    DocumentDesignerService.Template publish(@AuthenticationPrincipal CurrentUser actor,@PathVariable UUID tenantId,
            @PathVariable UUID branchId,@PathVariable UUID id,@RequestBody Revision request) {
        requirePublisher(actor,tenantId,branchId);
        return designer.publication(actor,tenantId,branchId,id,request.version(),true);
    }

    @PostMapping("/{id}/unpublish")
    DocumentDesignerService.Template unpublish(@AuthenticationPrincipal CurrentUser actor,@PathVariable UUID tenantId,
            @PathVariable UUID branchId,@PathVariable UUID id,@RequestBody Revision request) {
        requirePublisher(actor,tenantId,branchId);
        return designer.publication(actor,tenantId,branchId,id,request.version(),false);
    }

    @PostMapping("/preview")
    ResponseEntity<byte[]> preview(@AuthenticationPrincipal CurrentUser actor,@PathVariable UUID tenantId,
            @PathVariable UUID branchId,@RequestBody Preview request) {
        requireEditor(actor,tenantId,branchId);
        if (request.recordId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Select a transaction and preview language");
        }
        return designer.preview(actor,tenantId,branchId,request.type(),request.recordId(),arabicLocale(request.locale()),request.layout());
    }

    @GetMapping("/preview-data")
    ResponseEntity<TmsOnePdf.PreviewData> previewData(@AuthenticationPrincipal CurrentUser actor,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,@RequestParam DocumentType type,
            @RequestParam(required=false) UUID recordId,@RequestParam String locale) {
        requireEditor(actor,tenantId,branchId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(designer.previewData(actor,tenantId,branchId,type,recordId,arabicLocale(locale)));
    }

    @PostMapping("/preview-page")
    ResponseEntity<byte[]> previewPage(@AuthenticationPrincipal CurrentUser actor,@PathVariable UUID tenantId,
            @PathVariable UUID branchId,@RequestParam(defaultValue="1") int page,@RequestBody Preview request) {
        requireEditor(actor,tenantId,branchId);
        if (request.recordId() == null || page < 1 || page > 10000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Select a transaction and valid preview page");
        }
        var pdf = designer.preview(actor,tenantId,branchId,request.type(),request.recordId(),arabicLocale(request.locale()),request.layout());
        return DocumentPagePreview.render(pdf.getBody(),page);
    }

    static boolean arabicLocale(String locale) {
        if ("ar".equals(locale)) return true;
        if ("en".equals(locale)) return false;
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Select English or Arabic for printing");
    }

    private void requireEditor(CurrentUser actor, UUID tenant, UUID branch) {
        access.requireBranchPermission(actor,tenant,branch,"digital.configure");
    }

    private void requirePublisher(CurrentUser actor, UUID tenant, UUID branch) {
        requireEditor(actor,tenant,branch);
        access.requireBranchPermission(actor,tenant,branch,"digital.approve");
    }

    record Workspace(List<DocumentDesignerService.TypeInfo> types,List<DocumentDesignerService.Template> templates,
                     boolean canPublish,boolean canSetPrintDefaults,Map<DocumentType,UUID> printDefaults,
                     Map<DocumentType,String> printDefaultNames) { }
    record PrintDefault(UUID templateId) { }
    record Create(DocumentType type,String name,UUID customerId,DocumentLayout layout) { }
    record Edit(String name,int version,DocumentLayout layout) { }
    record Revision(int version) { }
    record Preview(DocumentType type,UUID recordId,String locale,DocumentLayout layout) { }
}
