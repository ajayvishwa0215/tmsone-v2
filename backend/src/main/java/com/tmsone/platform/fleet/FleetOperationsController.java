package com.tmsone.platform.fleet;

import com.tmsone.platform.analytics.AnalyticsWorkbook;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import com.tmsone.platform.settings.TenantFeatureFlags;
import com.tmsone.platform.shared.ExcelImport;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}")
class FleetOperationsController {
    private static final MediaType XLSX = MediaType.parseMediaType(
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private final TenantAccess access;
    private final TenantFeatureFlags features;
    private final FleetOperatingData data;
    private final FleetFuelService fuel;
    private final FleetFuelExcel fuelExcel;
    private final FleetLifecycleService lifecycle;

    FleetOperationsController(TenantAccess access, TenantFeatureFlags features, FleetOperatingData data, FleetFuelService fuel, FleetFuelExcel fuelExcel,
            FleetLifecycleService lifecycle) {
        this.access = access;
        this.features = features;
        this.data = data;
        this.fuel = fuel;
        this.fuelExcel = fuelExcel;
        this.lifecycle = lifecycle;
    }

    @GetMapping("/fleet-care/fuel/context")
    public FleetFuelService.FuelContext fuelContext(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId) {
        return fuel.context(scope(user, tenantId, branchId, "fleet_care.view"));
    }

    @GetMapping("/fleet-care/fuel/fills")
    public List<FleetFuelService.Fill> fills(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam(required = false) UUID vehicleId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        var scope = scope(user, tenantId, branchId, "fleet_care.view");
        LocalDate end = to == null ? LocalDate.now(scope.zone()) : to;
        return fuel.fills(scope, vehicleId, from == null ? end.minusDays(29) : from, end);
    }

    @GetMapping("/fleet-care/fuel/consumption")
    public FleetFuelService.FuelConsumption fuelConsumption(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId, @RequestParam(required = false) UUID vehicleId,
            @RequestParam(defaultValue = "7d") String period) {
        return fuel.consumption(scope(user, tenantId, branchId, "fleet_care.view"), vehicleId, period);
    }

    @GetMapping("/fleet-care/fuel/consumption/fills")
    public FleetFuelService.FuelConsumptionFills consumptionFills(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId, @RequestParam(required = false) UUID vehicleId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "1") int page) {
        return fuel.consumptionFills(scope(user, tenantId, branchId, "fleet_care.view"), vehicleId, from, to, page);
    }

    @GetMapping("/fleet-care/fuel/consumption/fills.xlsx")
    public ResponseEntity<StreamingResponseBody> exportConsumptionFills(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId, @RequestParam(required = false) UUID vehicleId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "en") String locale) {
        var scope = scope(user, tenantId, branchId, "fleet_care.view");
        features.requireEnabled(tenantId, TenantFeatureFlags.Feature.GRID_EXCEL_EXPORT);
        boolean french = "fr".equals(locale);
        String currency = " (" + scope.currency() + ")";
        var headings = List.of(
            new AnalyticsWorkbook.Heading(french ? "Référence" : "Reference", "المرجع", 25),
            new AnalyticsWorkbook.Heading(french ? "Véhicule" : "Vehicle", "المركبة", 25),
            new AnalyticsWorkbook.Heading(french ? "Trajet" : "Trip", "الرحلة", 18),
            new AnalyticsWorkbook.Heading(french ? "Date de saisie" : "Recorded at", "وقت التسجيل", 29),
            new AnalyticsWorkbook.Heading("Litres", "اللترات", 16, "NUMBER"),
            new AnalyticsWorkbook.Heading((french ? "Montant" : "Amount") + currency, "المبلغ" + currency, 20, "MONEY"));
        int limit = Math.min(100_000, 500_000 / headings.size());
        var fills = fuel.consumptionFillRows(scope, vehicleId, from, to, limit + 1, 0);
        if (fills.size() > limit) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Narrow the filters before exporting fuel fills");
        }
        Iterable<List<String>> rows = () -> fills.stream().map(fill -> Arrays.asList(
            fill.receiptReference(), fill.vehicleCode(), fill.tripReference(),
            fill.filledAt().atZoneSameInstant(scope.zone()).toOffsetDateTime().toString(),
            fill.litres().toPlainString(), fill.totalAmount().toPlainString())).iterator();
        var sheet = new AnalyticsWorkbook.Sheet(french ? "Pleins de carburant" : "Fuel fills", "تعبئات الوقود",
            headings, rows, true, List.of());
        String filename = "tmsOne.ai-fuel-fills-" + from + "-" + to + ".xlsx";
        return ResponseEntity.ok().contentType(XLSX).cacheControl(CacheControl.noStore())
            .headers(headers -> headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build()))
            .body(output -> AnalyticsWorkbook.writeSheets(output, List.of(sheet), "ar".equals(locale)));
    }

    @GetMapping("/fleet-care/fuel/fills/{fillId}")
    public FleetFuelService.Fill fuelFill(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID fillId) {
        return fuel.find(scope(user, tenantId, branchId, "fleet_care.view"), fillId);
    }

    @PostMapping("/fleet-care/fuel/fills")
    @ResponseStatus(HttpStatus.CREATED)
    public FleetFuelService.Fill recordFuel(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody FleetFuelService.FillInput request) {
        return fuel.create(scope(user, tenantId, branchId, "fleet_care.create"), request);
    }

    @PostMapping("/fleet-care/fuel/fills/{fillId}/review")
    public FleetFuelService.Fill review(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID fillId, @Valid @RequestBody FleetFuelService.ReviewInput request) {
        return fuel.review(scope(user, tenantId, branchId, "fleet_care.update"), fillId, request);
    }

    @GetMapping("/fleet-care/fuel/imports")
    public List<FleetFuelService.ImportReceipt> imports(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId) {
        return fuel.imports(scope(user, tenantId, branchId, "fleet_care.view"));
    }

    @PostMapping(path = "/fleet-care/fuel/imports", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public FleetFuelService.ImportReceipt importCsv(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam String provider, @RequestParam String reference,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam MultipartFile file) {
        return fuel.importCsv(scope(user, tenantId, branchId, "fleet_care.create"), provider, reference, from, to, file);
    }

    @GetMapping("/fleet-care/fuel/import/excel/template.xlsx")
    public ResponseEntity<byte[]> fuelExcelTemplate(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam(defaultValue = "en") String locale) {
        access.requireBranchPermission(user,tenantId,branchId,"fleet_care.create");
        return fuelExcel.template("ar".equals(locale));
    }

    @PostMapping(path = "/fleet-care/fuel/import/excel/{action:review|commit}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ExcelImport.Report fuelExcel(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable String action, @RequestParam String provider,
            @RequestParam String reference, @RequestParam String from, @RequestParam String to, @RequestParam MultipartFile file,
            @RequestParam(defaultValue = "en") String locale) {
        return fuelExcel.process(scope(user,tenantId,branchId,"fleet_care.create"),
            provider,reference,from,to,file,"ar".equals(locale),"commit".equals(action));
    }

    @GetMapping("/fleet-care/fuel/odometers")
    public List<FleetOperatingData.Meter> odometers(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam UUID vehicleId) {
        return data.readings(scope(user, tenantId, branchId, "fleet_care.view"), vehicleId);
    }

    @PostMapping("/fleet-care/fuel/odometers")
    @ResponseStatus(HttpStatus.CREATED)
    public FleetOperatingData.Meter reconcile(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody FleetFuelService.OdometerInput request) {
        return fuel.reconcile(scope(user, tenantId, branchId, "fleet_care.update"), request);
    }

    @GetMapping("/fleet/lifecycle/context")
    public FleetLifecycleService.LifecycleContext lifecycleContext(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        return lifecycle.context(scope(user, tenantId, branchId, "fleet.view"));
    }

    @GetMapping("/fleet/lifecycle")
    public FleetLifecycleService.LifecycleReport lifecycle(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId, @RequestParam UUID vehicleId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return lifecycle.report(scope(user, tenantId, branchId, "fleet.view"), vehicleId, from, to);
    }

    @PostMapping("/fleet/lifecycle/expenses")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, UUID> recordAssetCost(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody FleetLifecycleService.Expense request) {
        return Map.of("id", lifecycle.expense(scope(user, tenantId, branchId, "fleet.update"), request));
    }

    private FleetOperatingData.Scope scope(CurrentUser user, UUID tenant, UUID branch, String permission) {
        access.requireBranchPermission(user, tenant, branch, permission);
        return data.scope(tenant, branch, user.id());
    }
}
