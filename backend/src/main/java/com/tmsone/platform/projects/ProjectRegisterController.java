package com.tmsone.platform.projects;

import com.tmsone.platform.analytics.AnalyticsWorkbook;
import com.tmsone.platform.database.DatabaseScope;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import com.tmsone.platform.settings.GridSqlRules;
import com.tmsone.platform.settings.TenantFeatureFlags;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/projects")
class ProjectRegisterController {
    private final ProjectRegisters registers;
    private final ProjectService projects;
    private final TenantAccess access;
    private final TenantFeatureFlags features;

    ProjectRegisterController(ProjectRegisters registers, ProjectService projects, TenantAccess access, TenantFeatureFlags features) {
        this.registers = registers;
        this.projects = projects;
        this.access = access;
        this.features = features;
    }

    @GetMapping("/lookups")
    public Map<String,Object> lookups(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        return projects.lookups(scope(user,tenantId,branchId));
    }

    @GetMapping("/{projectId}/overview")
    public Map<String,Object> overview(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @PathVariable UUID projectId) {
        return projects.overview(scope(user,tenantId,branchId),projectId);
    }

    @GetMapping({"/register","/{projectId}/{listing:jobs|containers}/register"})
    public ProjectRegisters.Page page(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable(required = false) UUID projectId,
            @PathVariable(required = false) String listing,
            @ModelAttribute ProjectRegisters.Query query) {
        var scope = scope(user,tenantId,branchId);
        var kind = kind(listing);
        return registers.page(scope,kind,projectId,query,billing(user,tenantId,kind));
    }

    @PostMapping({"/register.xlsx","/{projectId}/{listing:jobs|containers}/register.xlsx"})
    public ResponseEntity<StreamingResponseBody> export(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable(required = false) UUID projectId,
            @PathVariable(required = false) String listing, @Valid @RequestBody Export request) {
        var scope = scope(user,tenantId,branchId);
        features.requireEnabled(tenantId,TenantFeatureFlags.Feature.GRID_EXCEL_EXPORT);
        var kind = kind(listing);
        boolean billing = billing(user,tenantId,kind);
        var keys = new HashSet<String>();
        for (var column : request.columns()) {
            kind.column(column.key(),billing);
            if (!keys.add(column.key())) throw GridSqlRules.invalid("Choose valid visible register columns");
        }
        long limit = Math.min(100_000, 500_000 / request.columns().size());
        if (registers.exportCount(scope,kind,projectId,request.query(),billing) > limit) {
            throw new ResponseStatusException(HttpStatus.valueOf(422),"Narrow the filters before exporting this register");
        }
        var headings = request.columns().stream().map(column -> new AnalyticsWorkbook.Heading(
            column.label(), column.label(), Math.clamp(column.label().length() + 7,16,42))).toList();
        boolean arabic = "ar".equals(request.locale());
        StreamingResponseBody workbook = output -> {
            try (var binding = DatabaseScope.bind(new DatabaseScope.Branch(tenantId,branchId))) {
                AnalyticsWorkbook.writeTextRows(output,headings,arabic,rows -> registers.export(scope,kind,projectId,request.query(),billing,
                    limit,row -> rows.accept(request.columns().stream().map(column -> cell(row,column.key(),kind == ProjectRegisters.Kind.PROJECTS)).toList())));
            }
        };
        String filename = switch (kind) {
            case PROJECTS -> "tmsOne.ai-projects.xlsx";
            case JOBS -> "tmsOne.ai-project-jobs.xlsx";
            case CONTAINERS -> "tmsOne.ai-project-containers.xlsx";
        };
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
            .cacheControl(CacheControl.noStore()).headers(headers -> headers.setContentDisposition(
                ContentDisposition.attachment().filename(filename).build())).body(workbook);
    }

    private static String cell(Map<String,Object> row, String key, boolean projects) {
        Object value = row.get(key);
        if (value == null) return "";
        return projects && key.equals("reference") ? value + " · " + row.get("name") : value.toString();
    }

    private ProjectStore.Scope scope(CurrentUser user, UUID tenantId, UUID branchId) {
        access.requireBranchPermission(user,tenantId,branchId,"transport.view");
        return new ProjectStore.Scope(tenantId,branchId,user.id());
    }

    private ProjectRegisters.Kind kind(String listing) {
        if (listing == null) return ProjectRegisters.Kind.PROJECTS;
        return "jobs".equals(listing) ? ProjectRegisters.Kind.JOBS : ProjectRegisters.Kind.CONTAINERS;
    }

    private boolean billing(CurrentUser user, UUID tenant, ProjectRegisters.Kind kind) {
        return kind == ProjectRegisters.Kind.JOBS && access.grantsFor(user,tenant).permissionKeys().contains("finance.view");
    }

    record Export(@NotNull @Valid ProjectRegisters.Query query, @NotEmpty @Size(max = 16) List<@NotNull @Valid Column> columns,
                  @NotNull @Pattern(regexp = "en|ar|fr") String locale) { }
    record Column(@NotBlank @Size(max = 40) String key, @NotBlank @Size(max = 250) String label) { }
}
