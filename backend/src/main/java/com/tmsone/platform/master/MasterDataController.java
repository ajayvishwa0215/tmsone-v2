package com.tmsone.platform.master;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import com.tmsone.platform.shared.ExcelImport.Report;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/branches/{branch}/master-data")
public class MasterDataController {
    private static final Set<String> FLEET = Set.of("GPS_DEVICE","CONTAINER","DOCUMENT_TYPE","VEHICLE_TYPE","TRAILER_TYPE");
    private static final Set<String> COMMERCIAL = Set.of("CHARGE_CODE","EXPENSE_CODE","TAX_CATEGORY");
    private final TenantAccess access;
    private final MasterCatalog catalog;
    private final MasterExcelImport excel;

    public MasterDataController(TenantAccess access,MasterCatalog catalog,MasterExcelImport excel) {
        this.access=access;
        this.catalog=catalog;
        this.excel=excel;
    }

    @GetMapping
    public List<MasterCatalog.Entry> list(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
                                         @PathVariable UUID branch,@RequestParam(required=false) String kind) {
        access.requireBranchAccess(user,tenant,branch);
        var grants=access.grantsFor(user,tenant).permissionKeys();
        if (kind!=null) {
            MasterCatalog.kind(kind);
            if (!grants.contains("settings.view") && !grants.contains(operationalPermission(kind)))
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Your role does not grant access to this master data");
            return catalog.list(tenant,branch,kind);
        }
        if (!grants.contains("settings.view"))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Your role does not grant access to the master data workspace");
        return catalog.list(tenant,branch,null);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public MasterCatalog.Entry create(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
                                      @PathVariable UUID branch,@Valid @RequestBody MasterCatalog.Input input) {
        return save(user,tenant,branch,null,input);
    }

    @PutMapping("/{id}")
    public MasterCatalog.Entry update(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
                                      @PathVariable UUID branch,@PathVariable UUID id,@Valid @RequestBody MasterCatalog.Input input) {
        return save(user,tenant,branch,id,input);
    }

    @GetMapping("/import/excel/template.xlsx")
    ResponseEntity<byte[]> importTemplate(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
            @PathVariable UUID branch,@RequestParam String kind,@RequestParam(defaultValue="en") String locale) {
        requireImportAccess(user,tenant,branch,kind);
        return excel.template(tenant,kind,"ar".equals(locale));
    }

    @PostMapping(value="/import/excel/review",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    Report reviewImport(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
            @PathVariable UUID branch,@RequestParam String kind,@RequestParam(defaultValue="en") String locale,
            @RequestParam MultipartFile file) {
        requireImportAccess(user,tenant,branch,kind);
        return excel.review(tenant,branch,kind,file,"ar".equals(locale));
    }

    @PostMapping(value="/import/excel/commit",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    Report commitImport(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
            @PathVariable UUID branch,@RequestParam String kind,@RequestParam(defaultValue="en") String locale,
            @RequestParam MultipartFile file) {
        requireImportAccess(user,tenant,branch,kind);
        return excel.commit(tenant,branch,user.id(),kind,file,"ar".equals(locale));
    }

    private void requireImportAccess(CurrentUser user,UUID tenant,UUID branch,String kind) {
        access.requireBranchPermission(user,tenant,branch,"settings.view");
        requireWriteAccess(user,tenant,branch,MasterExcelImport.checkedKind(kind));
    }

    private MasterCatalog.Entry save(CurrentUser user,UUID tenant,UUID branch,UUID id,MasterCatalog.Input input) {
        requireWriteAccess(user,tenant,branch,input.kind());
        return catalog.save(tenant,branch,user.id(),id,input);
    }

    private void requireWriteAccess(CurrentUser user,UUID tenant,UUID branch,String kind) {
        access.requireBranchPermission(user,tenant,branch,"settings.configure");
        if (COMMERCIAL.contains(kind)) access.requireBranchPermission(user,tenant,branch,"finance.configure");
    }

    private static String operationalPermission(String kind) {
        if ("GPS_DEVICE".equals(kind)) return "integrations.configure";
        if (Set.of("SUPPLIER","FOREMAN","PART_TYPE").contains(kind)) return "fleet_care.view";
        if (COMMERCIAL.contains(kind)) return "finance.view";
        if (FLEET.contains(kind)) return "fleet.view";
        return "transport.view";
    }
}
