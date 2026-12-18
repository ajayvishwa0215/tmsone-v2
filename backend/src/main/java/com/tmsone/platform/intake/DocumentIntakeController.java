package com.tmsone.platform.intake;

import com.tmsone.platform.digital.DigitalAccess;
import com.tmsone.platform.digital.DigitalAccess.Scope;
import com.tmsone.platform.digital.DigitalFiles;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import com.tmsone.platform.settings.TenantFeatureFlags;
import com.tmsone.platform.settings.TenantFeatureFlags.Feature;
import com.tmsone.platform.intake.DocumentIntakeFields.Kind;
import com.tmsone.platform.intake.DocumentIntakeService.Detail;
import com.tmsone.platform.intake.DocumentIntakeService.Entry;
import com.tmsone.platform.intake.DocumentIntakeService.Link;
import com.tmsone.platform.intake.DocumentIntakeService.Reject;
import com.tmsone.platform.intake.DocumentIntakeService.Review;
import com.tmsone.platform.intake.DocumentIntakeService.ReviewVersion;
import com.tmsone.platform.intake.DocumentIntakeService.UploadResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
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
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/branches/{branch}/digital/intake/{kind}")
class DocumentIntakeController {
    private final DigitalAccess digital;
    private final TenantAccess access;
    private final DocumentIntakeService intake;
    private final TenantFeatureFlags features;
    private final DocumentIntakeMasters masters;

    DocumentIntakeController(DigitalAccess digital,TenantAccess access,DocumentIntakeService intake,TenantFeatureFlags features,
            DocumentIntakeMasters masters) {
        this.digital = digital;
        this.access = access;
        this.intake = intake;
        this.features = features;
        this.masters = masters;
    }

    @GetMapping
    List<Entry> register(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,@PathVariable Kind kind) {
        return intake.register(scope(user,tenant,branch,kind,"view"),kind);
    }

    @GetMapping("/links")
    List<Link> links(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,@PathVariable Kind kind,
            @RequestParam(defaultValue="") @Size(max=180) String q) {
        return intake.links(scope(user,tenant,branch,kind,"view"),kind,q);
    }

    @PostMapping(consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    UploadResult upload(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,@PathVariable Kind kind,
            @RequestParam("file") MultipartFile file) {
        return intake.upload(scope(user,tenant,branch,kind,"create"),kind,DigitalFiles.read(file));
    }

    @GetMapping("/{id}")
    Detail detail(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,@PathVariable Kind kind,@PathVariable UUID id) {
        return intake.detail(scope(user,tenant,branch,kind,"view"),kind,id);
    }

    @GetMapping("/{id}/source")
    ResponseEntity<byte[]> source(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
            @PathVariable Kind kind,@PathVariable UUID id) {
        return DigitalFiles.download(intake.source(scope(user,tenant,branch,kind,"view"),kind,id));
    }

    @GetMapping("/{id}/history")
    List<ReviewVersion> history(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
            @PathVariable Kind kind,@PathVariable UUID id) {
        return intake.history(scope(user,tenant,branch,kind,"view"),kind,id);
    }

    @PostMapping("/{id}/extract-again")
    Detail extractAgain(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
            @PathVariable Kind kind,@PathVariable UUID id,@Valid @RequestBody DocumentIntakeService.ExtractAgain input) {
        return intake.extractAgain(scope(user,tenant,branch,kind,"update"),kind,id,input.version());
    }

    @GetMapping(value="/{id}/preview",produces=MediaType.IMAGE_PNG_VALUE)
    ResponseEntity<byte[]> preview(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
            @PathVariable Kind kind,@PathVariable UUID id,@RequestParam(defaultValue="1") @Min(1) @Max(DocumentIntakeExtract.MAX_PAGES) int page) {
        byte[] content = intake.preview(scope(user,tenant,branch,kind,"view"),kind,id,page);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).cacheControl(CacheControl.noStore())
            .header("X-Content-Type-Options","nosniff").contentLength(content.length).body(content);
    }

    @PutMapping("/{id}/review")
    Detail review(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,@PathVariable Kind kind,
            @PathVariable UUID id,@Valid @RequestBody Review input) {
        return intake.review(scope(user,tenant,branch,kind,"update"),kind,id,input);
    }

    @PostMapping("/{id}/approve")
    Detail approve(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,@PathVariable Kind kind,
            @PathVariable UUID id,@Valid @RequestBody Review input) {
        Scope scope = scope(user,tenant,branch,kind,"update");
        access.requireBranchPermission(user,tenant,branch,switch(kind) {
            case ORDER -> "transport.create";
            case DELIVERY_NOTE -> "digital.create";
            case CARRIER_INVOICE -> "finance.create";
        });
        return intake.approve(user,scope,kind,id,input);
    }

    @PostMapping("/{id}/audit")
    CarrierInvoiceAudit.Report inspectCarrierInvoice(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
            @PathVariable UUID branch,@PathVariable Kind kind,@PathVariable UUID id,@Valid @RequestBody Review input) {
        return intake.inspectCarrierInvoice(scope(user,tenant,branch,kind,"view"),kind,id,input);
    }

    @PostMapping("/{id}/reject")
    Detail reject(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,@PathVariable Kind kind,
            @PathVariable UUID id,@Valid @RequestBody Reject input) {
        return intake.reject(scope(user,tenant,branch,kind,"update"),kind,id,input);
    }

    @GetMapping("/{id}/masters")
    DocumentIntakeMasters.Workspace masters(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
            @PathVariable UUID branch,@PathVariable Kind kind,@PathVariable UUID id) {
        return masters.workspace(scope(user,tenant,branch,kind,"view"),kind,id,access.grantsFor(user,tenant).permissionKeys());
    }

    @PostMapping("/{id}/masters/customer")
    DocumentIntakeMasters.Result customer(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
            @PathVariable UUID branch,@PathVariable Kind kind,@PathVariable UUID id,
            @Valid @RequestBody DocumentIntakeMasters.CustomerSubmission input) {
        Scope scope = scope(user,tenant,branch,kind,"update");
        var grants = access.grantsFor(user,tenant).permissionKeys();
        access.requireBranchPermission(user,tenant,branch,grants.contains("transport.create") ? "transport.create" : "settings.configure");
        return masters.findOrCreateCustomer(scope,kind,id,input);
    }

    @PostMapping("/{id}/masters/location")
    DocumentIntakeMasters.Result location(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
            @PathVariable UUID branch,@PathVariable Kind kind,@PathVariable UUID id,
            @Valid @RequestBody DocumentIntakeMasters.LocationSubmission input) {
        Scope scope = scope(user,tenant,branch,kind,"update");
        access.requireBranchPermission(user,tenant,branch,"settings.configure");
        return masters.findOrCreateLocation(scope,kind,id,input);
    }

    @PostMapping("/{id}/masters/carrier")
    Map<String,Object> carrier(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
            @PathVariable UUID branch,@PathVariable Kind kind,@PathVariable UUID id,
            @Valid @RequestBody DocumentIntakeMasters.CarrierSubmission input) {
        Scope scope = scope(user,tenant,branch,kind,"update");
        access.requireBranchPermission(user,tenant,branch,"digital.create");
        return masters.createCarrier(scope,kind,id,input);
    }

    private Scope scope(CurrentUser user,UUID tenant,UUID branch,Kind kind,String action) {
        Scope scope = digital.require(user,tenant,branch,action,null);
        access.requireBranchPermission(user,tenant,branch,kind == Kind.CARRIER_INVOICE ? "finance.view" : "transport.view");
        features.requireEnabled(tenant,Feature.DOCUMENT_INTAKE);
        return scope;
    }
}
