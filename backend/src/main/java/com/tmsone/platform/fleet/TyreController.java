package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.TyreInputs.*;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import com.tmsone.platform.shared.ExcelImport;
import jakarta.validation.Valid;
import java.util.UUID;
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
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/fleet-care/tyres")
public class TyreController {
    private final TenantAccess access;
    private final TyreLifecycleService tyres;
    private final TyreExcelImport excel;

    public TyreController(TenantAccess access, TyreLifecycleService tyres, TyreExcelImport excel) {
        this.access = access;
        this.tyres = tyres;
        this.excel = excel;
    }

    @GetMapping
    public TyreReadStore.Workspace workspace(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        return tyres.workspace(scope(user, tenantId, branchId, "view"));
    }

    @GetMapping("/{tyreId}")
    public TyreReadStore.Detail detail(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tyreId) {
        return tyres.detail(scope(user, tenantId, branchId, "view"), tyreId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TyreReadStore.Detail register(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody Register input) {
        return tyres.register(scope(user, tenantId, branchId, "create"), input);
    }

    @PutMapping("/{tyreId}/master")
    public TyreReadStore.Detail updateMaster(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tyreId, @Valid @RequestBody UpdateMaster input) {
        return tyres.updateMaster(scope(user, tenantId, branchId, "update"), tyreId, input);
    }

    @GetMapping("/import/excel/template.xlsx")
    public ResponseEntity<byte[]> template(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam(defaultValue = "en") String locale) {
        scope(user, tenantId, branchId, "create");
        return excel.template("ar".equals(locale));
    }

    @PostMapping(value = "/import/excel/review", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ExcelImport.Report reviewWorkbook(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam("file") MultipartFile file,
            @RequestParam(defaultValue = "en") String locale) {
        return excel.review(scope(user, tenantId, branchId, "create"), file, "ar".equals(locale));
    }

    @PostMapping(value = "/import/excel/commit", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ExcelImport.Report commitWorkbook(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam("file") MultipartFile file,
            @RequestParam(defaultValue = "en") String locale) {
        return excel.commit(scope(user, tenantId, branchId, "create"), file, "ar".equals(locale));
    }

    @PostMapping("/{tyreId}/inspections")
    public TyreReadStore.Detail inspect(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tyreId, @Valid @RequestBody Inspect input) {
        return tyres.inspect(scope(user, tenantId, branchId, "update"), tyreId, input);
    }

    @PostMapping("/{tyreId}/movements")
    public TyreReadStore.Detail move(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tyreId, @Valid @RequestBody Move input) {
        return tyres.move(scope(user, tenantId, branchId, "update"), tyreId, input);
    }

    @PostMapping("/{tyreId}/remove")
    public TyreReadStore.Detail remove(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tyreId, @Valid @RequestBody Remove input) {
        return tyres.remove(scope(user, tenantId, branchId, "update"), tyreId, input);
    }

    @PostMapping("/{tyreId}/retreads")
    public TyreReadStore.Detail sendForRetread(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tyreId, @Valid @RequestBody SendRetread input) {
        return tyres.sendForRetread(scope(user, tenantId, branchId, "update"), tyreId, input);
    }

    @PostMapping("/{tyreId}/retreads/{retreadId}/receive")
    public TyreReadStore.Detail receiveRetread(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tyreId, @PathVariable UUID retreadId,
            @Valid @RequestBody ReceiveRetread input) {
        return tyres.receiveRetread(scope(user, tenantId, branchId, "update"), tyreId, retreadId, input);
    }

    @PostMapping("/{tyreId}/dispose")
    public TyreReadStore.Detail dispose(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tyreId, @Valid @RequestBody Dispose input) {
        return tyres.dispose(scope(user, tenantId, branchId, "update"), tyreId, input);
    }

    private TyreScope scope(CurrentUser user, UUID tenantId, UUID branchId, String operation) {
        access.requireBranchPermission(user, tenantId, branchId, "fleet_care." + operation);
        return new TyreScope(tenantId, branchId, user.id());
    }
}
