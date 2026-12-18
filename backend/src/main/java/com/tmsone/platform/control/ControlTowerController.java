package com.tmsone.platform.control;

import static com.tmsone.platform.control.ControlTowerTypes.*;

import com.tmsone.platform.analytics.AnalyticsWorkbook;
import com.tmsone.platform.database.DatabaseScope;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import com.tmsone.platform.settings.TenantFeatureFlags;
import com.tmsone.platform.settings.TenantFeatureFlags.Feature;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/control-tower")
public class ControlTowerController {
    private static final MediaType XLSX = MediaType.parseMediaType(
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private final TenantAccess access;
    private final JdbcTemplate jdbc;
    private final ControlTowerQueries queries;
    private final ControlTowerDeliveryPerformance deliveryPerformance;
    private final ControlTowerAlerts alerts;
    private final ControlTowerForecast forecast;
    private final ControlTowerRegisters registers;
    private final TenantFeatureFlags features;

    ControlTowerController(TenantAccess access,JdbcTemplate jdbc,ControlTowerQueries queries,ControlTowerDeliveryPerformance deliveryPerformance,
            ControlTowerAlerts alerts,ControlTowerForecast forecast,ControlTowerRegisters registers,TenantFeatureFlags features) {
        this.access=access;
        this.jdbc=jdbc;
        this.queries=queries;
        this.deliveryPerformance=deliveryPerformance;
        this.alerts=alerts;
        this.forecast=forecast;
        this.registers=registers;
        this.features=features;
    }

    @GetMapping("/overview")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Overview overview(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @RequestParam(defaultValue="14") int days,@RequestParam(defaultValue="true") boolean includeRecent) {
        Scope scope=scope(user,tenantId,branchId,false);
        if (!Set.of(7,14,30).contains(days)) throw invalidDays("Choose 7, 14 or 30 days");
        boolean revenueVisible=canViewRevenue(scope);
        return new Overview(scope.freshness(),revenueVisible,queries.metrics(scope,revenueVisible),queries.fleet(scope),
            queries.trends(scope,days,revenueVisible),
            alerts.alerts(scope),includeRecent && scope.can("transport.view") ? queries.recentTrips(scope) : List.of());
    }

    @GetMapping("/live")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Live live(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId) {
        Scope scope=scope(user,tenantId,branchId,true);
        var trips=queries.moving(scope);
        return new Live(scope.freshness(),queries.metrics(scope,canViewRevenue(scope)),trips,alerts.alerts(scope),
            queries.attachLivePositions(scope,trips));
    }

    @GetMapping("/delivery-performance")
    @Transactional(readOnly=true)
    public ControlTowerDeliveryPerformance.Trend deliveryPerformance(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,@RequestParam(defaultValue="30d") String period) {
        return deliveryPerformance.trend(scope(user,tenantId,branchId,true),period);
    }

    @GetMapping("/delivery-performance/drill")
    @Transactional(readOnly=true)
    public ControlTowerDeliveryPerformance.EvidencePage deliveryEvidence(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam ControlTowerDeliveryPerformance.EvidenceKind kind,@RequestParam(defaultValue="1") int page) {
        return deliveryPerformance.evidence(scope(user,tenantId,branchId,true),from,to,kind,page);
    }

    @GetMapping("/delivery-performance/drill.xlsx")
    @Transactional(readOnly=true)
    public ResponseEntity<StreamingResponseBody> deliveryEvidenceExport(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam ControlTowerDeliveryPerformance.EvidenceKind kind,
            @RequestParam(defaultValue="en") @Pattern(regexp="en|ar|fr") String locale) {
        Scope scope=scope(user,tenantId,branchId,true);
        features.requireEnabled(tenantId,Feature.GRID_EXCEL_EXPORT);
        var sheet=deliveryPerformance.evidenceExport(scope,from,to,kind,locale);
        String filename="tmsOne.ai-trips-"+from+"-"+to+"-"+kind.name().toLowerCase(Locale.ROOT)+".xlsx";
        return ResponseEntity.ok().contentType(XLSX).cacheControl(CacheControl.noStore())
            .headers(headers->headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build()))
            .body(output->AnalyticsWorkbook.writeSheets(output,List.of(sheet),locale.equals("ar")));
    }

    @GetMapping("/lane-ranking")
    public LaneRanking laneRanking(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @RequestParam(defaultValue="30") int days,@RequestParam(defaultValue="10") int limit) {
        Scope scope=scope(user,tenantId,branchId,true);
        features.requireEnabled(tenantId,Feature.ASSISTANT);
        if (days < 1 || days > 90) throw invalidDays("Choose between 1 and 90 days");
        if (limit < 1 || limit > 20) throw invalidDays("Choose between 1 and 20 lanes");
        return queries.laneRanking(scope,days,limit);
    }

    @GetMapping("/trips/{id}")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> trip(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID id,@RequestParam(defaultValue="false") boolean includeCancelled) {
        return queries.detail(scope(user,tenantId,branchId,true),id,includeCancelled);
    }

    @GetMapping("/register/{kind}")
    public Drill register(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable String kind,@RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date) {
        Scope scope=scope(user,tenantId,branchId,false);
        requireRegisterAccess(scope,kind);
        if (date != null && (date.isBefore(scope.today().minusDays(29)) || date.isAfter(scope.today()))) {
            throw invalidDays("Choose a date in the last 30 branch days");
        }
        return queries.drill(scope,kind,date);
    }

    @GetMapping("/register/{kind}/page")
    public ControlTowerRegisters.Page registerPage(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,@PathVariable String kind,
            @ModelAttribute ControlTowerRegisters.Query query) {
        Scope scope=scope(user,tenantId,branchId,false);
        requireRegisterAccess(scope,kind);
        return registers.page(scope,kind,query);
    }

    @PostMapping("/register/{kind}/page.xlsx")
    ResponseEntity<StreamingResponseBody> registerExport(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,@PathVariable String kind,
            @Valid @RequestBody ExportRequest request) {
        Scope scope=scope(user,tenantId,branchId,false);
        requireRegisterAccess(scope,kind);
        features.requireEnabled(tenantId,Feature.GRID_EXCEL_EXPORT);
        var keys=request.columns().stream().map(ExportColumn::key).toList();
        if (new HashSet<>(keys).size()!=keys.size()) throw invalidDays("Choose distinct dashboard register columns");
        long limit=Math.min(100_000,500_000 / keys.size());
        if (registers.exportCount(scope,kind,request.query(),keys)>limit) {
            throw new ResponseStatusException(HttpStatus.valueOf(422),"Narrow the filters before exporting this dashboard register");
        }
        var headings=request.columns().stream().map(column->new AnalyticsWorkbook.Heading(
            column.label(),column.label(),Math.clamp(column.label().length()+7,16,42))).toList();
        StreamingResponseBody workbook=output->{
            try (var binding=DatabaseScope.bind(new DatabaseScope.Branch(tenantId,branchId))) {
                AnalyticsWorkbook.writeTextRows(output,headings,"ar".equals(request.locale()),
                    rows->registers.export(scope,kind,request.query(),keys,limit,rows));
            }
        };
        return ResponseEntity.ok().contentType(XLSX).cacheControl(CacheControl.noStore())
            .headers(headers->headers.setContentDisposition(ContentDisposition.attachment()
                .filename("tmsOne.ai-"+kind+".xlsx").build())).body(workbook);
    }

    record ExportRequest(@NotNull @Valid ControlTowerRegisters.Query query,
                         @NotEmpty @Size(max=16) List<@NotNull @Valid ExportColumn> columns,
                         @NotNull @Pattern(regexp="en|ar|fr") String locale) { }

    record ExportColumn(@NotBlank @Size(max=40) String key,@NotBlank @Size(max=250) String label) { }

    private void requireRegisterAccess(Scope scope,String kind) {
        if ("issued-revenue".equals(kind) && !canViewRevenue(scope)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Dashboard revenue is not available");
        }
    }

    @GetMapping("/forecast")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Forecast forecast(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @RequestParam(defaultValue="7") int days) {
        Scope scope=scope(user,tenantId,branchId,true);
        if (!Set.of(7,14).contains(days)) throw invalidDays("Choose 7 or 14 days");
        return forecast.plan(scope,days);
    }

    private Scope scope(CurrentUser user,UUID tenant,UUID branch,boolean transport) {
        access.requireBranchPermission(user,tenant,branch,"control_tower.view");
        Set<String> permissions=Set.copyOf(access.grantsFor(user,tenant).permissionKeys());
        if (transport && !permissions.contains("transport.view")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Transport view access is required");
        }
        return jdbc.queryForObject("""
            SELECT b.timezone,t.currency FROM branches b JOIN tenants t ON t.id=b.tenant_id
            WHERE b.tenant_id=? AND b.id=? AND b.active
            """,(rs,n)->new Scope(tenant,branch,ZoneId.of(rs.getString("timezone")),rs.getString("currency").strip(),
                permissions,Instant.now()),tenant,branch);
    }

    private boolean canViewRevenue(Scope scope) {
        return scope.can("finance.view") && features.enabled(scope.tenant(),Feature.EXECUTIVE_DASHBOARD_REVENUE);
    }

    private static ResponseStatusException invalidDays(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);
    }
}
