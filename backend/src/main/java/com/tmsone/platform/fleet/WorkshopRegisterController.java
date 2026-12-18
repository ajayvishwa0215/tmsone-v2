package com.tmsone.platform.fleet;

import com.tmsone.platform.analytics.AnalyticsWorkbook;
import com.tmsone.platform.database.DatabaseScope;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import com.tmsone.platform.settings.TenantFeatureFlags;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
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
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/fleet-care/workshop")
class WorkshopRegisterController {
    private static final MediaType XLSX = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private final TenantAccess access;
    private final WorkshopService workshop;
    private final WorkshopRegisters registers;
    private final TenantFeatureFlags features;

    WorkshopRegisterController(TenantAccess access, WorkshopService workshop, WorkshopRegisters registers, TenantFeatureFlags features) {
        this.access = access;
        this.workshop = workshop;
        this.registers = registers;
        this.features = features;
    }

    @GetMapping("/overview")
    public Map<String, Object> overview(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        return registers.overview(scope(user, tenantId, branchId));
    }

    @GetMapping("/form-options")
    public Map<String, Object> formOptions(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                           @RequestParam(defaultValue = "false") boolean breakdown) {
        return registers.formOptions(scope(user, tenantId, branchId), breakdown);
    }

    @GetMapping("/schedules/{scheduleId:[0-9a-fA-F-]+}")
    public Map<String, Object> schedule(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                        @PathVariable UUID scheduleId) {
        return workshop.schedule(scope(user, tenantId, branchId), scheduleId);
    }

    @GetMapping("/{kind:jobs|schedules|breakdowns}/register")
    public Map<String, Object> page(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                    @PathVariable String kind, @ModelAttribute WorkshopRegisters.Query query) {
        return registers.page(scope(user, tenantId, branchId), WorkshopRegisters.Kind.valueOf(kind.toUpperCase(Locale.ROOT)), null, query);
    }

    @GetMapping("/jobs/{jobId}/movements/register")
    public Map<String, Object> movements(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                         @PathVariable UUID jobId, @ModelAttribute WorkshopRegisters.Query query) {
        return registers.page(scope(user, tenantId, branchId), WorkshopRegisters.Kind.MOVEMENTS, jobId, query);
    }

    @PostMapping("/{kind:jobs|schedules|breakdowns}/register.xlsx")
    public ResponseEntity<StreamingResponseBody> export(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable String kind, @Valid @RequestBody ExportRequest request) {
        return export(scope(user, tenantId, branchId), WorkshopRegisters.Kind.valueOf(kind.toUpperCase(Locale.ROOT)), null, request);
    }

    @PostMapping("/jobs/{jobId}/movements/register.xlsx")
    public ResponseEntity<StreamingResponseBody> exportMovements(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID jobId, @Valid @RequestBody ExportRequest request) {
        return export(scope(user, tenantId, branchId), WorkshopRegisters.Kind.MOVEMENTS, jobId, request);
    }

    private WorkshopScope scope(CurrentUser user, UUID tenantId, UUID branchId) {
        access.requireBranchPermission(user, tenantId, branchId, "fleet_care.view");
        return new WorkshopScope(tenantId, branchId, user.id());
    }

    private ResponseEntity<StreamingResponseBody> export(WorkshopScope scope, WorkshopRegisters.Kind kind, UUID jobId, ExportRequest request) {
        features.requireEnabled(scope.tenantId(), TenantFeatureFlags.Feature.GRID_EXCEL_EXPORT);
        var distinct = new HashSet<String>();
        for (var column : request.columns()) {
            kind.column(column.key());
            if (!distinct.add(column.key())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose distinct workshop columns");
        }
        long limit = Math.min(100_000, 500_000 / request.columns().size());
        if (registers.exportCount(scope, kind, jobId, request.query()) > limit) {
            throw new ResponseStatusException(HttpStatus.valueOf(422), "Narrow the filters before exporting this register");
        }
        var headings = request.columns().stream().map(column -> new AnalyticsWorkbook.Heading(
            column.label(), column.label(), Math.clamp(column.label().length() + 7, 16, 42))).toList();
        var fileName = "workshop-" + kind.name().toLowerCase(Locale.ROOT) + ".xlsx";
        StreamingResponseBody response = output -> {
            try (var binding = DatabaseScope.bind(new DatabaseScope.Branch(scope.tenantId(), scope.branchId()))) {
                AnalyticsWorkbook.writeTextRows(output, headings, "ar".equals(request.locale()), target ->
                    registers.export(scope, kind, jobId, request.query(), limit, row -> target.accept(
                        request.columns().stream().map(column -> cell(row, column.key())).toList())));
            }
        };
        return ResponseEntity.ok().contentType(XLSX).cacheControl(CacheControl.noStore()).headers(headers -> headers
            .setContentDisposition(ContentDisposition.attachment().filename(fileName).build())).body(response);
    }

    private static String cell(Map<String, Object> row, String key) {
        return switch (key) {
            case "vehicle" -> combine(row, "vehicleCode", "vehicleName");
            case "part" -> combine(row, "sku", "partDescription");
            case "store" -> combine(row, "storeName", "bin");
            case "valueAmount" -> "RETURN".equals(row.get("movementType")) ? "-" + value(row, key) : value(row, key);
            case "category" -> combine(row, "category", "description");
            case "targetDate" -> combine(row, "priority", "targetDate");
            case "dueDate" -> combine(row, "dueDate", "dueOdometerKm");
            case "partsCost" -> value(row, WorkshopPartsStore.number(row, "reservedQuantity").signum() > 0 ? "reservedQuantity" : key);
            default -> value(row, key);
        };
    }

    private static String combine(Map<String, Object> row, String first, String second) {
        String left = value(row, first);
        String right = value(row, second);
        if (left.isBlank()) return right;
        return right.isBlank() ? left : left + " · " + right;
    }

    private static String value(Map<String, Object> row, String key) {
        return row.get(key) == null ? "" : row.get(key).toString();
    }

    record ExportRequest(@NotNull @Valid WorkshopRegisters.Query query,
                         @NotEmpty @Size(max = 12) List<@NotNull @Valid ExportColumn> columns,
                         @NotNull @Pattern(regexp = "en|ar|fr") String locale) { }

    record ExportColumn(@NotBlank @Size(max = 40) String key, @NotBlank @Size(max = 250) String label) { }
}
