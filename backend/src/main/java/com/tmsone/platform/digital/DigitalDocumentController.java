package com.tmsone.platform.digital;

import com.tmsone.platform.commercial.DigitalInvoicePrint;
import com.tmsone.platform.digital.DigitalDocuments.Entry;
import com.tmsone.platform.digital.DigitalDocuments.Link;
import com.tmsone.platform.digital.DigitalDocuments.LinkType;
import com.tmsone.platform.digital.DigitalDocuments.Revision;
import com.tmsone.platform.digital.DigitalDocuments.Source;
import com.tmsone.platform.digital.DigitalDocuments.Upload;
import com.tmsone.platform.digital.DigitalDocuments.Visibility;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/digital/documents")
class DigitalDocumentController {
    private final TenantAccess tenantAccess;
    private final DigitalAccess access;
    private final DigitalDocuments documents;
    private final DigitalInvoicePrint invoices;

    DigitalDocumentController(TenantAccess tenantAccess, DigitalAccess access, DigitalDocuments documents, DigitalInvoicePrint invoices) {
        this.tenantAccess=tenantAccess;
        this.access=access;
        this.documents=documents;
        this.invoices=invoices;
    }

    @GetMapping
    List<Entry> register(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @RequestParam(defaultValue="") @Size(max=240) String q,@RequestParam(defaultValue="false") boolean archived) {
        return documents.register(visibility(user,tenantId,branchId),q,archived);
    }

    @GetMapping("/{source}/{id}")
    ResponseEntity<Entry> detail(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable Source source,@PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(documents.find(visibility(user,tenantId,branchId),source,id));
    }

    @GetMapping("/links")
    List<Link> links(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @RequestParam LinkType type,@RequestParam(defaultValue="") @Size(max=240) String q) {
        var scope=access.require(user,tenantId,branchId,"create",null);
        if (type == LinkType.INVOICE) tenantAccess.requireBranchPermission(user,tenantId,branchId,"finance.view");
        return documents.links(scope,type,q);
    }

    @PostMapping(consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    Map<String,UUID> create(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @Valid @ModelAttribute Upload input,@RequestParam MultipartFile file) {
        var scope=access.require(user,tenantId,branchId,"create",null);
        if (input.linkType() == LinkType.INVOICE) tenantAccess.requireBranchPermission(user,tenantId,branchId,"finance.view");
        return Map.of("id",documents.create(scope,input,DigitalFiles.read(file)));
    }

    @GetMapping("/{id}/revisions")
    List<Revision> revisions(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID id) {
        return documents.revisions(visibility(user,tenantId,branchId),id);
    }

    @PostMapping(path="/{id}/revisions",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    Map<String,UUID> revise(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID id,@RequestParam MultipartFile file,@RequestParam(required=false) @Size(max=1000) String note) {
        var scope=access.require(user,tenantId,branchId,"update",null);
        return Map.of("id",documents.revise(scope,id,DigitalFiles.read(file),note));
    }

    @PutMapping("/{id}/status")
    Map<String,UUID> status(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID id,@Valid @RequestBody Status input) {
        var scope=access.require(user,tenantId,branchId,"update",null);
        return Map.of("id",documents.status(scope,id,input.status()));
    }

    @GetMapping("/{source}/{id}/file")
    ResponseEntity<?> file(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable Source source,@PathVariable UUID id,@RequestParam(required=false) Integer revision,
            @RequestParam(defaultValue="en") String locale) {
        var caller=visibility(user,tenantId,branchId);
        if (source == Source.INVOICE) {
            documents.find(caller,source,id);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(new MediaType("text","html",StandardCharsets.UTF_8))
                .header("Content-Security-Policy","default-src 'none'; img-src data:; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
                .body(invoices.renderIssued(caller.scope(),id,"ar".equals(locale)));
        }
        return DigitalFiles.download(documents.download(caller,source,id,revision));
    }

    private Visibility visibility(CurrentUser user,UUID tenant,UUID branch) {
        var scope=access.actor(user,tenant,branch);
        List<String> keys=scope.internal() ? tenantAccess.grantsFor(user,tenant).permissionKeys() : List.of();
        return Visibility.forPermissions(scope,keys);
    }

    record Status(@NotBlank @Pattern(regexp="ACTIVE|ARCHIVED") String status) { }
}
