package com.tmsone.platform.control;

import com.tmsone.platform.control.ControlTowerTypes.Scope;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import com.tmsone.platform.settings.TenantFeatureFlags;
import com.tmsone.platform.settings.TenantFeatureFlags.Feature;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/control-tower/assistant")
class AssistantQueriesController {
    private final TenantAccess access;
    private final TenantFeatureFlags features;
    private final JdbcTemplate jdbc;
    private final AssistantQueries queries;
    private final ControlTowerQueries tower;

    AssistantQueriesController(TenantAccess access, TenantFeatureFlags features, JdbcTemplate jdbc,
                               AssistantQueries queries, ControlTowerQueries tower) {
        this.access = access;
        this.features = features;
        this.jdbc = jdbc;
        this.queries = queries;
        this.tower = tower;
    }

    @GetMapping
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Answer ask(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
               @RequestParam Kind kind, @RequestParam(required = false) String reference,
               @RequestParam(required = false) Integer days, @RequestParam(required = false) Integer limit,
               @RequestParam(required = false) Period period) {
        access.requireBranchPermission(user,tenantId,branchId,"control_tower.view");
        Set<String> permissions = Set.copyOf(access.grantsFor(user,tenantId).permissionKeys());
        require(permissions,"transport.view");
        if (kind == Kind.UNBILLED) require(permissions,"finance.view");
        features.requireEnabled(tenantId,Feature.ASSISTANT);
        Scope scope = jdbc.queryForObject("""
            SELECT b.timezone,t.currency FROM branches b JOIN tenants t ON t.id=b.tenant_id
            WHERE b.tenant_id=? AND b.id=? AND b.active
            """, (rs, row) -> new Scope(tenantId,branchId,ZoneId.of(rs.getString("timezone")),
                rs.getString("currency").strip(),permissions,Instant.now()),tenantId,branchId);

        int rowLimit = limit == null ? (kind == Kind.LANES ? 10 : 50) : limit;
        if (rowLimit < 1 || rowLimit > (kind == Kind.LANES ? 20 : 100)) {
            throw invalid(kind == Kind.LANES ? "Choose between 1 and 20 lanes" : "Choose between 1 and 100 records");
        }
        if (kind == Kind.TRACKING) {
            if (reference == null || reference.isBlank() || reference.strip().length() > 120) {
                throw invalid("Enter an order, trip or customer reference up to 120 characters");
            }
            return answer(scope,kind,null,queries.tracking(scope,reference.strip(),rowLimit));
        }
        if (kind == Kind.LATE) return answer(scope,kind,null,queries.late(scope,rowLimit));
        int dayCount = days == null ? (kind == Kind.LANES ? 30 : 7) : days;
        if (dayCount < 1 || dayCount > 90) throw invalid("Choose between 1 and 90 days");
        DateRange range = dateRange(scope.today(),dayCount,period);
        if (kind == Kind.UNBILLED) {
            return answer(scope,kind,range,queries.unbilled(scope,range.from(),range.to(),rowLimit));
        }
        var ranking = tower.laneRanking(scope,range.from(),range.to(),rowLimit);
        return new Answer(kind,scope.fetchedAt(),scope.timezone().getId(),range.from(),range.to(),
            ranking.lanes().size(),ranking.lanes());
    }

    private static Answer answer(Scope scope, Kind kind, DateRange range, AssistantQueries.Listing<?> results) {
        return new Answer(kind,scope.fetchedAt(),scope.timezone().getId(),
            range == null ? null : range.from(),range == null ? null : range.to(),results.total(),results.rows());
    }

    private static DateRange dateRange(LocalDate today, int days, Period period) {
        if (period == Period.LAST_MONTH) {
            LocalDate end = today.withDayOfMonth(1).minusDays(1);
            return new DateRange(end.withDayOfMonth(1),end);
        }
        if (period == Period.LAST_WEEK) {
            LocalDate end = today.minusDays(today.getDayOfWeek().getValue());
            return new DateRange(end.minusDays(6),end);
        }
        return new DateRange(today.minusDays(days - 1),today);
    }

    private static void require(Set<String> permissions, String permission) {
        if (!permissions.contains(permission)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Your role cannot view the records needed for this question");
        }
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);
    }

    enum Kind { TRACKING, LATE, UNBILLED, LANES }
    enum Period { LAST_MONTH, LAST_WEEK }
    private record DateRange(LocalDate from,LocalDate to) { }
    record Answer(Kind kind, Instant asOf, String timezone, LocalDate from, LocalDate to, long total, List<?> rows) { }
}
