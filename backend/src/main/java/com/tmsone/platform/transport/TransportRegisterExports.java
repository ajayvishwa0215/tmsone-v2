package com.tmsone.platform.transport;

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
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
class TransportRegisterExports {
    private static final MediaType XLSX = MediaType.parseMediaType(
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private static final int MAX_ROWS = 100_000;
    private static final int MAX_CELLS = 500_000;
    private final TransportRegisters registers;
    private final TenantAccess access;
    private final TenantFeatureFlags features;

    TransportRegisterExports(TransportRegisters registers, TenantAccess access, TenantFeatureFlags features) {
        this.registers = registers;
        this.access = access;
        this.features = features;
    }

    @PostMapping("/api/v1/tenants/{tenant}/branches/{branch}/transport/{register:orders|loads|trips|tracking}/register.xlsx")
    ResponseEntity<StreamingResponseBody> export(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenant, @PathVariable UUID branch, @PathVariable String register,
            @Valid @RequestBody ExportRequest request) {
        access.requireBranchPermission(user, tenant, branch, "transport.view");
        features.requireEnabled(tenant, TenantFeatureFlags.Feature.GRID_EXCEL_EXPORT);
        var kind = TransportRegisters.Kind.fromPath(register);
        var permitted = switch (kind) {
            case ORDERS -> Set.of("reference", "customerName", "route", "cargoDescription", "weightTonnes", "pickupAt", "rate", "status", "priority", "deliveryAt");
            case TRACKING -> Set.of("reference", "customerName", "route", "tripReference", "vehicleName", "latestEta", "status");
            case LOADS -> Set.of("reference", "name", "orderCount", "totalWeightTonnes", "vehicleName", "equipment", "totalRate", "status");
            case TRIPS -> Set.of("reference", "firstOrderReference", "orderReference", "vehicleName", "driverName", "route", "plannedDispatchAt", "status");
        };
        var keys = new HashSet<String>();
        for (ExportColumn column : request.columns()) {
            if (!permitted.contains(column.key()) || !keys.add(column.key())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose valid visible register columns");
            }
        }
        var scope = new TransportScope(tenant, branch, user.id());
        long limit = Math.min(MAX_ROWS, MAX_CELLS / request.columns().size());
        if (registers.exportCount(scope, kind, request.query()) > limit) {
            throw new ResponseStatusException(HttpStatus.valueOf(422), "Narrow the filters before exporting this register");
        }
        var headings = request.columns().stream().map(column -> new AnalyticsWorkbook.Heading(
            column.label(), column.label(), Math.clamp(column.label().length() + 7, 16, 42))).toList();
        boolean arabic = "ar".equals(request.locale());
        boolean unplanned = Boolean.TRUE.equals(request.query().eligibleOnly()) || Boolean.TRUE.equals(request.query().unplanned());
        StreamingResponseBody workbook = output -> {
            try (var binding = DatabaseScope.bind(new DatabaseScope.Branch(tenant, branch))) {
                AnalyticsWorkbook.writeTextRows(output, headings, arabic, rows -> registers.export(scope, kind,
                    request.query(), limit, row -> rows.accept(request.columns().stream()
                        .map(column -> cell(kind, row, column.key(), arabic, unplanned)).toList())));
            }
        };
        return ResponseEntity.ok().contentType(XLSX).cacheControl(CacheControl.noStore())
            .headers(headers -> headers.setContentDisposition(ContentDisposition.attachment()
                .filename("tmsOne.ai-" + register + ".xlsx").build())).body(workbook);
    }

    private static String cell(TransportRegisters.Kind kind, Map<String, Object> row, String key, boolean arabic,
                               boolean unplanned) {
        if ("route".equals(key)) {
            if (kind == TransportRegisters.Kind.TRIPS && ((Number) row.get("stopCount")).longValue() <= 1) {
                return value(row, "routeName");
            }
            String from = value(row, kind == TransportRegisters.Kind.TRIPS ? "firstStopLocation" : "pickupLocation");
            String to = value(row, kind == TransportRegisters.Kind.TRIPS ? "lastStopLocation" : "deliveryLocation");
            return from.isBlank() || to.isBlank() ? value(row, "routeName") : from + (arabic ? " ← " : " → ") + to;
        }
        return switch (kind) {
            case TRACKING -> value(row, key);
            case ORDERS -> switch (key) {
                case "reference" -> unplanned ? combine(value(row, key), value(row, "customerName")) : value(row, key);
                case "cargoDescription" -> combine(value(row, key), value(row, "weightTonnes") + (arabic ? " طن" : " t"));
                case "pickupAt" -> unplanned ? combine(value(row, key), value(row, "deliveryAt")) : value(row, key);
                default -> value(row, key);
            };
            case LOADS -> switch (key) {
                case "reference" -> combine(value(row, key), value(row, "name"));
                case "totalWeightTonnes" -> value(row, key) + " / " + value(row, "capacityTonnes");
                case "vehicleName" -> value(row, key).isBlank() ? value(row, "equipment") : value(row, key);
                default -> value(row, key);
            };
            case TRIPS -> switch (key) {
                case "reference" -> combine(value(row, key), value(row, "cargoDescription"));
                case "orderReference" -> value(row, "firstOrderReference");
                case "vehicleName" -> combine(value(row, key), value(row, "trailerName"));
                default -> value(row, key);
            };
        };
    }

    private static String combine(String first, String second) {
        if (first.isBlank()) return second;
        return second.isBlank() ? first : first + " · " + second;
    }

    private static String value(Map<String, Object> row, String key) {
        return row.get(key) == null ? "" : row.get(key).toString();
    }

    record ExportRequest(@NotNull @Valid TransportRegisters.Query query,
                         @NotEmpty @Size(max = 16) List<@NotNull @Valid ExportColumn> columns,
                         @NotNull @Pattern(regexp = "en|ar|fr") String locale) { }

    record ExportColumn(@NotBlank @Size(max = 40) String key, @NotBlank @Size(max = 250) String label) { }
}
