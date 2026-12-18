package com.tmsone.platform.projects;

import static com.tmsone.platform.documents.TmsOnePdf.field;

import com.tmsone.platform.documents.TmsOnePdf;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import com.tmsone.platform.shared.ExcelImport;
import jakarta.validation.Valid;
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
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/projects")
class ProjectController {
    private static final MediaType XLSX =
        MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final TenantAccess access;
    private final ProjectService projects;
    private final ProjectProfitability profitability;
    private final ProjectExcelImport excelImport;

    ProjectController(TenantAccess access, ProjectService projects, ProjectProfitability profitability, ProjectExcelImport excelImport) {
        this.access = access;
        this.projects = projects;
        this.profitability = profitability;
        this.excelImport = excelImport;
    }

    @GetMapping
    public Map<String,Object> list(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId) {
        return projects.workspace(scope(user,tenantId,branchId,"transport.view"));
    }

    @GetMapping("/import/excel/template.xlsx")
    public ResponseEntity<byte[]> excelTemplate(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,
            @PathVariable UUID branchId,@RequestParam(defaultValue="en") String locale) {
        scope(user,tenantId,branchId,"transport.create");
        return excelImport.template("ar".equals(locale));
    }

    @PostMapping(value="/import/excel/review",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public ExcelImport.Report reviewExcel(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,
            @PathVariable UUID branchId,@RequestParam("file") MultipartFile file,@RequestParam(defaultValue="en") String locale) {
        return excelImport.review(scope(user,tenantId,branchId,"transport.create"),file,"ar".equals(locale));
    }

    @PostMapping(value="/import/excel/commit",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public ExcelImport.Report commitExcel(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,
            @PathVariable UUID branchId,@RequestParam("file") MultipartFile file,@RequestParam(defaultValue="en") String locale) {
        return excelImport.commit(scope(user,tenantId,branchId,"transport.create"),file,"ar".equals(locale));
    }

    @GetMapping("/{projectId}")
    public Map<String,Object> detail(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID projectId) {
        return projects.project(scope(user,tenantId,branchId,"transport.view"),projectId);
    }

    @GetMapping("/{projectId}/profitability")
    public ProjectProfitability.Report profitability(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID projectId) {
        var scope = scope(user,tenantId,branchId,"transport.view");
        access.requireBranchPermission(user,tenantId,branchId,"finance.view");
        return profitability.report(scope,projectId);
    }

    @GetMapping("/{projectId}/profitability/export.pdf")
    public ResponseEntity<byte[]> profitabilityPdf(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID projectId, @RequestParam(defaultValue="en") String locale) {
        var report = exportableProfitability(user,tenantId,branchId,projectId);
        return ProjectProfitabilityPdf.render(report.projectReference(),report,"ar".equals(locale));
    }

    @GetMapping("/{projectId}/profitability/export.xlsx")
    public ResponseEntity<byte[]> profitabilityWorkbook(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID projectId, @RequestParam(defaultValue="en") String locale) {
        var report = exportableProfitability(user,tenantId,branchId,projectId);
        boolean arabic = "ar".equals(locale);
        String reference = report.projectReference();
        String filename = "tmsOne.ai-project-pnl-" + reference.replaceAll("[^A-Za-z0-9_-]","-")
            + (arabic ? "-ar.xlsx" : "-en.xlsx");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(XLSX)
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(filename).build().toString())
            .header("X-Content-Type-Options","nosniff")
            .body(ProjectProfitabilityWorkbook.render(reference,report,arabic));
    }

    private ProjectProfitability.Report exportableProfitability(CurrentUser user,UUID tenantId,UUID branchId,UUID projectId) {
        access.requireBranchPermission(user,tenantId,branchId,"finance.export");
        return profitability(user,tenantId,branchId,projectId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String,Object> create(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @Valid @RequestBody ProjectInputs.Project input) {
        return projects.saveProject(scope(user,tenantId,branchId,"transport.create"),null,input);
    }

    @PutMapping("/{projectId}")
    public Map<String,Object> update(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID projectId,@Valid @RequestBody ProjectInputs.Project input) {
        return projects.saveProject(scope(user,tenantId,branchId,"transport.update"),projectId,input);
    }

    @PostMapping("/{projectId}/actions")
    public Map<String,Object> projectAction(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID projectId,@Valid @RequestBody ProjectInputs.ProjectAction input) {
        return projects.reopen(scope(user,tenantId,branchId,"transport.update"),projectId,input.version(),input.reason());
    }

    @GetMapping("/{projectId}/links")
    public Map<String,Object> links(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID projectId) {
        return projects.links(scope(user,tenantId,branchId,"transport.view"),projectId);
    }

    @GetMapping("/{projectId}/jobs/{jobId}")
    public Map<String,Object> job(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID projectId,@PathVariable UUID jobId) {
        return projects.job(scope(user,tenantId,branchId,"transport.view"),projectId,jobId);
    }

    @PostMapping("/{projectId}/jobs")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String,Object> createJob(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID projectId,@Valid @RequestBody ProjectInputs.Job input) {
        return projects.saveJob(scope(user,tenantId,branchId,"transport.create"),projectId,null,input);
    }

    @GetMapping("/{projectId}/jobs/{jobId}/pdf")
    public ResponseEntity<byte[]> jobPdf(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID projectId,@PathVariable UUID jobId,@RequestParam(defaultValue="en") String locale,
            @RequestParam(defaultValue="job-sheet") String layout) {
        boolean deliveryOrder = "delivery-order".equals(layout);
        if (!deliveryOrder && !"job-sheet".equals(layout)) throw ProjectService.invalid("Choose a supported job document");
        var job = projects.job(scope(user,tenantId,branchId,"transport.view"),projectId,jobId);
        if (deliveryOrder && (job.get("deliveryOrderReference")==null || "CANCELLED".equals(job.get("status")))) {
            throw ProjectService.conflict("A delivery order requires an active job with a delivery reference");
        }
        var doc = TmsOnePdf.document("ar".equals(locale),false,deliveryOrder ? "Delivery order" : "Transport job sheet",
            deliveryOrder ? "أمر التسليم" : "ورقة مهمة النقل",job.get(deliveryOrder ? "deliveryOrderReference" : "reference"));
        return doc.facts(job,
                field("reference","Job reference","مرجع المهمة"),field("deliveryOrderReference","Delivery order","أمر التسليم"),
                field("customerName","Customer","العميل"),field("orderReference","Transport order","طلب النقل"),
                field("tripReference","Trip","الرحلة"),field("containerNumber","Container","الحاوية"),
                field("originName","Pickup","الاستلام"),field("destinationName","Delivery","التسليم"),
                field("startAt","Start","البدء"),field("endAt","End","الانتهاء"))
            .records("Cargo","البضائع",TmsOnePdf.records(job,"materials"),
                field("description","Material","المادة"),field("quantity","Quantity","الكمية"),
                field("unit","Unit","الوحدة"),field("weightTonnes","Weight (tonnes)","الوزن (طن)"))
            .download("tmsOne.ai-"+layout+"-"+job.get("reference")+".pdf");
    }

    @PutMapping("/{projectId}/jobs/{jobId}")
    public Map<String,Object> updateJob(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID projectId,@PathVariable UUID jobId,@Valid @RequestBody ProjectInputs.Job input) {
        return projects.saveJob(scope(user,tenantId,branchId,"transport.update"),projectId,jobId,input);
    }

    @PostMapping("/{projectId}/jobs/{jobId}/actions")
    public Map<String,Object> jobAction(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID projectId,@PathVariable UUID jobId,@Valid @RequestBody ProjectInputs.Action input) {
        return projects.action(scope(user,tenantId,branchId,"transport.update"),projectId,jobId,input);
    }

    @GetMapping("/{projectId}/jobs/{jobId}/billing")
    public Map<String,Object> jobBilling(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID projectId,@PathVariable UUID jobId) {
        return projects.billing(scope(user,tenantId,branchId,"finance.view"),projectId,jobId);
    }

    private ProjectStore.Scope scope(CurrentUser user,UUID tenant,UUID branch,String permission) {
        access.requireBranchPermission(user,tenant,branch,permission);
        return new ProjectStore.Scope(tenant,branch,user.id());
    }
}
