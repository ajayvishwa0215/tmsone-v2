package com.tmsone.platform.audit;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import com.tmsone.platform.settings.GridRules;
import com.tmsone.platform.settings.GridRules.Rule;
import com.tmsone.platform.settings.TenantFeatureFlags;
import com.tmsone.platform.settings.TenantFeatureFlags.Feature;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/branches/{branch}/settings/operating/audit")
class AuditTrailController {
    private static final MediaType XLSX =
        MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private final AuditTrail trail;
    private final TenantAccess access;
    private final TenantFeatureFlags features;

    AuditTrailController(AuditTrail trail, TenantAccess access, TenantFeatureFlags features) {
        this.trail = trail;
        this.access = access;
        this.features = features;
    }

    @GetMapping
    ResponseEntity<AuditTrail.Page> list(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
           @PathVariable UUID branch,@Valid @ModelAttribute AuditTrail.Filters filters,
           @RequestParam(required=false) @Size(max=2400) String before,
           @RequestParam(required=false) @Size(max=GridRules.MAX_JSON_LENGTH) String columnFilters) {
        var visibility = requireAccess(user,tenant,branch,false);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(trail.page(user,tenant,branch,visibility,filters,gridRules(tenant,columnFilters),before));
    }

    @PostMapping(consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AuditTrail.Page> filter(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
           @PathVariable UUID branch,@Valid @RequestBody GridRequest request) {
        return list(user,tenant,branch,request.filters(),request.before(),request.columnFilters());
    }

    @GetMapping("/options")
    ResponseEntity<AuditTrail.Options> options(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
           @PathVariable UUID branch) {
        var visibility = requireAccess(user,tenant,branch,false);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(trail.options(tenant,branch,visibility));
    }

    @GetMapping("/events/{source}/{id}")
    ResponseEntity<AuditTrail.Detail> detail(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
           @PathVariable UUID branch,@PathVariable String source,@PathVariable UUID id) {
        var visibility = requireAccess(user,tenant,branch,false);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(trail.detail(user,tenant,branch,visibility,source,id));
    }

    @GetMapping("/export.xlsx")
    ResponseEntity<byte[]> export(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
           @PathVariable UUID branch,@Valid @ModelAttribute AuditTrail.Filters filters,
           @RequestParam(required=false) @Size(max=GridRules.MAX_JSON_LENGTH) String columnFilters,
           @RequestParam(required=false) @Size(max=24) String columns,
           @RequestParam(defaultValue="en") @Pattern(regexp="en|ar") String locale) {
        var visibility = requireAccess(user,tenant,branch,true);
        features.requireEnabled(tenant,Feature.GRID_EXCEL_EXPORT);
        byte[] workbook = trail.export(tenant,branch,visibility,filters,gridRules(tenant,columnFilters),columns,"ar".equals(locale));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(XLSX)
            .headers(headers -> headers.setContentDisposition(ContentDisposition.attachment()
                .filename("tmsOne.ai-audit-trail.xlsx").build()))
            .body(workbook);
    }

    @PostMapping(value="/export.xlsx",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<byte[]> exportGrid(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
           @PathVariable UUID branch,@Valid @RequestBody GridRequest request) {
        return export(user,tenant,branch,request.filters(),request.columnFilters(),request.columns(),request.filters().locale());
    }

    @GetMapping("/export.pdf")
    ResponseEntity<byte[]> exportPdf(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
           @PathVariable UUID branch,@Valid @ModelAttribute AuditTrail.Filters filters,
           @RequestParam(required=false) @Size(max=GridRules.MAX_JSON_LENGTH) String columnFilters,
           @RequestParam(defaultValue="en") @Pattern(regexp="en|ar") String locale) {
        var visibility = requireAccess(user,tenant,branch,true);
        return trail.exportPdf(tenant,branch,visibility,filters,gridRules(tenant,columnFilters),"ar".equals(locale));
    }

    @PostMapping(value="/export.pdf",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<byte[]> exportGridPdf(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
           @PathVariable UUID branch,@Valid @RequestBody GridRequest request) {
        return exportPdf(user,tenant,branch,request.filters(),request.columnFilters(),request.filters().locale());
    }

    private List<Rule> gridRules(UUID tenant, String encoded) {
        if (encoded==null || encoded.isBlank()) return List.of();
        features.requireEnabled(tenant,Feature.GRID_FILTERS);
        return GridRules.parse(encoded);
    }

    private AuditTrail.Visibility requireAccess(CurrentUser user, UUID tenant, UUID branch, boolean export) {
        access.requireBranchAccess(user,tenant,branch);
        var grants = access.grantsFor(user,tenant);
        if (!grants.permissionKeys().contains("audit.trail.view")
                || export && !grants.permissionKeys().contains("audit.trail.export")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Your role does not grant access to the audit trail");
        }
        return new AuditTrail.Visibility(user.id(),grants.canManageIam(),Set.copyOf(grants.permissionKeys()));
    }

    record GridRequest(@NotNull @Valid AuditTrail.Filters filters,
                       @Size(max=GridRules.MAX_JSON_LENGTH) String columnFilters,
                       @Size(max=2400) String before,@Size(max=24) String columns) { }
}
