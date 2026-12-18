package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.FleetManagementInputs.*;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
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
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/fleet")
public class FleetManagementController {
    private final TenantAccess access;
    private final FleetManagementResources resources;
    private final FleetManagementCompliance compliance;

    public FleetManagementController(TenantAccess access, FleetManagementResources resources, FleetManagementCompliance compliance) {
        this.access = access;
        this.resources = resources;
        this.compliance = compliance;
    }

    @GetMapping("/context")
    public Map<String, Object> context(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        return resources.context(scope(user, tenantId, branchId, "view"));
    }

    @GetMapping("/resources")
    public List<Map<String, Object>> listResources(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam(required = false) String kind) {
        return resources.list(scope(user, tenantId, branchId, "view"), kind);
    }

    @GetMapping("/resources/{resourceId}")
    public Map<String, Object> resource(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID resourceId) {
        return resources.detail(scope(user, tenantId, branchId, "view"), resourceId);
    }

    @PostMapping("/assets")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createAsset(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody AssetInput input) {
        return resources.saveAsset(scope(user, tenantId, branchId, "create"), null, input);
    }

    @PutMapping("/assets/{resourceId}")
    public Map<String, Object> updateAsset(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID resourceId, @Valid @RequestBody AssetInput input) {
        return resources.saveAsset(scope(user, tenantId, branchId, "update"), resourceId, input);
    }

    @PostMapping("/drivers")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createDriver(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody DriverInput input) {
        return resources.saveDriver(scope(user, tenantId, branchId, "create"), null, input);
    }

    @PutMapping("/drivers/{resourceId}")
    public Map<String, Object> updateDriver(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID resourceId, @Valid @RequestBody DriverInput input) {
        return resources.saveDriver(scope(user, tenantId, branchId, "update"), resourceId, input);
    }

    @PostMapping("/resources/{resourceId}/availability")
    public Map<String, Object> changeAvailability(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID resourceId, @Valid @RequestBody AvailabilityInput input) {
        return resources.changeAvailability(scope(user, tenantId, branchId, "update"), resourceId, input);
    }

    @GetMapping("/compliance")
    public List<Map<String, Object>> listCompliance(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam(required = false) UUID resourceId) {
        return compliance.list(scope(user, tenantId, branchId, "view"), resourceId);
    }

    @GetMapping("/compliance/{recordId}")
    public Map<String, Object> complianceRecord(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID recordId) {
        return compliance.detail(scope(user, tenantId, branchId, "view"), recordId);
    }

    @PostMapping("/compliance")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createCompliance(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody ComplianceInput input) {
        return compliance.create(scope(user, tenantId, branchId, "create"), input);
    }

    @PostMapping("/compliance/{recordId}/actions")
    public Map<String, Object> updateCompliance(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID recordId, @Valid @RequestBody ComplianceAction input) {
        return compliance.action(scope(user, tenantId, branchId, "update"), recordId, input);
    }

    @PostMapping(path = "/compliance/{recordId}/evidence", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> upload(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID recordId, @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String description) throws IOException {
        return compliance.attach(scope(user, tenantId, branchId, "update"), recordId, file, description);
    }

    @GetMapping("/compliance/{recordId}/evidence/{evidenceId}")
    public ResponseEntity<byte[]> download(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID recordId, @PathVariable UUID evidenceId) {
        var file = compliance.download(scope(user, tenantId, branchId, "view"), recordId, evidenceId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.filename(), StandardCharsets.UTF_8).build().toString())
            .header("X-Content-Type-Options", "nosniff").contentType(MediaType.parseMediaType(file.type())).body(file.bytes());
    }

    @GetMapping("/compliance-rules")
    public ComplianceRules rules(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        return compliance.rules(scope(user, tenantId, branchId, "view"));
    }

    @PutMapping("/compliance-rules")
    public ComplianceRules updateRules(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody ComplianceRules rules) {
        return compliance.saveRules(scope(user, tenantId, branchId, "configure"), rules);
    }

    private FleetManagementScope scope(CurrentUser user, UUID tenantId, UUID branchId, String action) {
        access.requireBranchPermission(user, tenantId, branchId, "fleet." + action);
        return new FleetManagementScope(tenantId, branchId, user.id());
    }
}
