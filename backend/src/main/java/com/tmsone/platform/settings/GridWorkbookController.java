package com.tmsone.platform.settings;

import com.tmsone.platform.analytics.AnalyticsWorkbook;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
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
class GridWorkbookController {
    private static final MediaType XLSX = MediaType.parseMediaType(
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private static final int MAX_ROWS = 100_000;
    private static final int MAX_COLUMNS = 128;
    private static final int MAX_CELLS = 500_000;
    private static final int MAX_TEXT_LENGTH = 32_767;
    private final TenantAccess access;
    private final TenantFeatureFlags features;

    GridWorkbookController(TenantAccess access, TenantFeatureFlags features) {
        this.access = access;
        this.features = features;
    }

    @PostMapping("/api/v1/tenants/{tenant}/branches/{branch}/settings/grid-export.xlsx")
    ResponseEntity<StreamingResponseBody> export(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenant, @PathVariable UUID branch, @RequestBody GridSnapshot snapshot) {
        access.requireBranchAccess(user, tenant, branch);
        features.requireEnabled(tenant, TenantFeatureFlags.Feature.GRID_EXCEL_EXPORT);
        validate(snapshot);
        var headings = snapshot.columns().stream()
            .map(label -> new AnalyticsWorkbook.Heading(label, label, Math.clamp(label.length() + 7, 16, 42))).toList();
        var sheet = new AnalyticsWorkbook.Sheet("Grid", "الجدول", headings, snapshot.rows(), true, List.of());
        return ResponseEntity.ok()
            .contentType(XLSX)
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"tmsOne.ai-grid.xlsx\"")
            .body(output -> AnalyticsWorkbook.writeSheets(output, List.of(sheet), "ar".equals(snapshot.locale())));
    }

    private static void validate(GridSnapshot snapshot) {
        var columns = snapshot.columns();
        var rows = snapshot.rows();
        if (!"en".equals(snapshot.locale()) && !"ar".equals(snapshot.locale())
                || columns == null || columns.isEmpty() || columns.size() > MAX_COLUMNS
                || columns.stream().anyMatch(label -> label == null || label.isBlank() || label.length() > 250)
                || rows == null || rows.isEmpty() || rows.size() > MAX_ROWS
                || (long) rows.size() * columns.size() > MAX_CELLS
                || rows.stream().anyMatch(row -> row == null || row.size() != columns.size()
                    || row.stream().filter(Objects::nonNull).anyMatch(cell -> cell.length() > MAX_TEXT_LENGTH))) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Invalid grid workbook snapshot");
        }
    }

    record GridSnapshot(String locale, List<String> columns, List<List<String>> rows) { }
}
