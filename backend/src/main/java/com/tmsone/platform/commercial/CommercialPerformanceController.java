package com.tmsone.platform.commercial;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/commercial")
class CommercialPerformanceController {

    private final TenantAccess access;
    private final NamedParameterJdbcTemplate db;
    private final CommercialProfitability profitability;
    private final CommercialShipmentProfitability shipmentProfitability;
    private final CommercialLeakage leakage;
    private final CommercialProfitabilitySignoff signoff;

    CommercialPerformanceController(TenantAccess access, NamedParameterJdbcTemplate db,
            CommercialProfitability profitability, CommercialShipmentProfitability shipmentProfitability,
            CommercialLeakage leakage, CommercialProfitabilitySignoff signoff) {
        this.access = access;
        this.db = db;
        this.profitability = profitability;
        this.shipmentProfitability = shipmentProfitability;
        this.leakage = leakage;
        this.signoff = signoff;
    }

    @GetMapping("/performance/context")
    Context context(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        return scope(user, tenantId, branchId, "view");
    }

    @GetMapping("/profitability")
    CommercialProfitability.Report profit(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @RequestParam LocalDate from, @RequestParam LocalDate to,
            @RequestParam(defaultValue = "TRIP") CommercialProfitability.Dimension dimension,
            @RequestParam(required = false) String group) {
        Context context = scope(user, tenantId, branchId, "view");
        return profitability.report(period(tenantId, branchId, context, from, to), dimension, group);
    }

    @PostMapping("/profitability/periods")
    @ResponseStatus(HttpStatus.CREATED)
    CommercialProfitabilitySignoff.SignedPeriod signPeriod(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId, @Valid @RequestBody SignPeriod input) {
        Context context = scope(user,tenantId,branchId,"view");
        access.requireBranchPermission(user,tenantId,branchId,"finance.approve");
        return signoff.sign(period(tenantId,branchId,context,input.from(),input.to()),user.id(),input.note());
    }

    @GetMapping("/profitability/shipments")
    CommercialShipmentProfitability.Report shipmentProfit(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @RequestParam LocalDate from, @RequestParam LocalDate to) {
        Context context = scope(user, tenantId, branchId, "view");
        return shipmentProfitability.report(period(tenantId, branchId, context, from, to));
    }

    @GetMapping("/profitability/periods/{periodId}/policy")
    List<CommercialProfitabilitySignoff.RuleSnapshot> signedPolicy(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId, @PathVariable UUID periodId) {
        Context context = scope(user,tenantId,branchId,"view");
        return signoff.policy(period(tenantId,branchId,context,context.businessDate(),context.businessDate()),periodId);
    }

    @GetMapping(value = "/profitability/export", produces = "text/csv")
    ResponseEntity<String> export(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @RequestParam LocalDate from, @RequestParam LocalDate to,
            @RequestParam(defaultValue = "TRIP") CommercialProfitability.Dimension dimension) {
        Context context = scope(user, tenantId, branchId, "view");
        access.requireBranchPermission(user, tenantId, branchId, "finance.export");
        var report = profitability.report(period(tenantId, branchId, context, from, to), dimension, null);
        StringBuilder csv = new StringBuilder("\uFEFFGroup,Jobs,Currency,Expected revenue,Issued net revenue,Estimated cost,Actual cost,Cost variance,Contribution,Margin percent\r\n");
        for (var row : report.rows()) {
            csv.append(csvCell(row.label())).append(',').append(row.jobs()).append(',').append(context.currency())
                .append(',').append(row.expectedRevenue()).append(',').append(row.revenue()).append(',').append(row.estimatedCost())
                .append(',').append(row.actualCost()).append(',').append(row.costVariance()).append(',').append(row.profit())
                .append(',').append(row.marginPercent() == null ? "" : row.marginPercent()).append("\r\n");
        }
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
            .cacheControl(CacheControl.noStore()).header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=tmsOne.ai-profitability.csv")
            .body(csv.toString());
    }

    @GetMapping("/leakage")
    CommercialLeakage.Register leakage(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @RequestParam LocalDate from, @RequestParam LocalDate to) {
        Context context = scope(user, tenantId, branchId, "view");
        return leakage.register(period(tenantId, branchId, context, from, to));
    }

    static String csvCell(String original) {
        String value = original.stripLeading();
        if (!value.isEmpty() && "=+-@".indexOf(value.charAt(0)) >= 0) value = "'" + value;
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private Context scope(CurrentUser user, UUID tenantId, UUID branchId, String permission) {
        access.requireBranchPermission(user, tenantId, branchId, "finance." + permission);
        return db.queryForObject("""
            SELECT t.currency,b.timezone FROM branches b JOIN tenants t ON t.id=b.tenant_id
            WHERE b.tenant_id=:tenant AND b.id=:branch
            """, new MapSqlParameterSource("tenant", tenantId).addValue("branch", branchId),
            (rs, row) -> new Context(rs.getString("currency").strip(), LocalDate.now(ZoneId.of(rs.getString("timezone")))));
    }

    private static Period period(UUID tenantId, UUID branchId, Context context, LocalDate from, LocalDate to) {
        if (from.getYear() < 1900 || to.getYear() > 9999 || to.isBefore(from) || ChronoUnit.DAYS.between(from, to) > 365) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a valid report period of up to 366 days");
        }
        return new Period(tenantId, branchId, context.currency(), context.businessDate(), from, to);
    }

    static BigDecimal money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP);
    }

    record Context(String currency, LocalDate businessDate) { }
    record SignPeriod(@NotNull LocalDate from,@NotNull LocalDate to,@Size(max = 1000) String note) { }

    record Period(UUID tenant, UUID branch, String currency, LocalDate businessDate, LocalDate from, LocalDate to) {
        MapSqlParameterSource parameters() {
            return new MapSqlParameterSource(Map.of("tenant", tenant, "branch", branch,
                "currency", currency, "today", businessDate, "from", from, "to", to));
        }
    }
}
