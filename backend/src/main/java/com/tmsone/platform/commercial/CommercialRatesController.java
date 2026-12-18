package com.tmsone.platform.commercial;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import com.tmsone.platform.shared.ExcelImport;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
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
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/commercial/rates")
class CommercialRatesController {
    private final TenantAccess access;
    private final CommercialRatesService service;

    CommercialRatesController(TenantAccess access, CommercialRatesService service) {
        this.access=access;
        this.service=service;
    }

    @GetMapping
    public CommercialRateStore.Workspace workspace(@AuthenticationPrincipal CurrentUser actor,
            @PathVariable UUID tenantId,@PathVariable UUID branchId) {
        require(actor,tenantId,branchId,"view");
        return service.workspace(tenantId,branchId);
    }

    @GetMapping("/{rateId}")
    public CommercialRateStore.Detail detail(@AuthenticationPrincipal CurrentUser actor,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,@PathVariable UUID rateId) {
        require(actor,tenantId,branchId,"view");
        return service.detail(tenantId,branchId,rateId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CommercialRateStore.Detail create(@AuthenticationPrincipal CurrentUser actor,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,@Valid @RequestBody CommercialRateInputs.Terms input) {
        require(actor,tenantId,branchId,"create");
        return service.create(tenantId,branchId,actor.id(),input);
    }

    @PutMapping("/{rateId}")
    public CommercialRateStore.Detail edit(@AuthenticationPrincipal CurrentUser actor,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,@PathVariable UUID rateId,
            @Valid @RequestBody CommercialRateInputs.Terms input) {
        require(actor,tenantId,branchId,"update");
        return service.update(tenantId,branchId,actor.id(),rateId,input);
    }

    @PostMapping("/{rateId}/actions")
    public CommercialRateStore.Detail action(@AuthenticationPrincipal CurrentUser actor,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,@PathVariable UUID rateId,
            @Valid @RequestBody CommercialRateInputs.Action input) {
        String operation = Set.of("APPROVE","RETURN_TO_DRAFT","SUSPEND").contains(input.action()) ? "approve" : "update";
        require(actor,tenantId,branchId,operation);
        return service.action(tenantId,branchId,actor.id(),rateId,input);
    }

    @PostMapping("/quote")
    public CommercialRateQuote quote(@AuthenticationPrincipal CurrentUser actor,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,@Valid @RequestBody CommercialRateInputs.QuoteInput input) {
        require(actor,tenantId,branchId,"view");
        return service.quote(tenantId,branchId,input);
    }

    @PostMapping(path="/imports",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public CommercialRatesService.Imported importRates(@AuthenticationPrincipal CurrentUser actor,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,@RequestParam(required=false) UUID contractId,
            @RequestParam(required=false) UUID customerId,@RequestParam(required=false) String contractCode,
            @RequestParam(required=false) String contractName,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate effectiveFrom,@RequestParam MultipartFile file) {
        require(actor,tenantId,branchId,"create");
        return service.importSheet(tenantId,branchId,actor.id(),customerId,contractId,contractCode,contractName,effectiveFrom,file);
    }

    @GetMapping("/import/excel/template.xlsx")
    public ResponseEntity<byte[]> rateTemplate(@AuthenticationPrincipal CurrentUser actor,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,@RequestParam(defaultValue="en") String locale) {
        require(actor,tenantId,branchId,"create");
        return CommercialRateExcel.template("ar".equals(locale));
    }

    @PostMapping(path="/import/excel/{stage:review|commit}",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public ExcelImport.Report excelRates(@AuthenticationPrincipal CurrentUser actor,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,@PathVariable String stage,
            @ModelAttribute CommercialRateExcel.Target target,@RequestParam(defaultValue="en") String locale,
            @RequestParam MultipartFile file) {
        require(actor,tenantId,branchId,"create");
        return service.importExcel(tenantId,branchId,actor.id(),target,file,"ar".equals(locale),"commit".equals(stage));
    }

    private void require(CurrentUser actor,UUID tenant,UUID branch,String action) {
        access.requireBranchPermission(actor,tenant,branch,"finance."+action);
    }
}
