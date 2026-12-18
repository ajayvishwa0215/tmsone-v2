package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.FleetTrendData.*;

import com.tmsone.platform.fleet.FleetPerformanceData.Cadence;
import com.tmsone.platform.fleet.FleetPerformanceData.Scope;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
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
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/analytics/reports/fleet-performance")
class FleetTrendController {
    private static final int WINDOW_COUNT = 8;
    private static final Set<String> ACTIVITY_COUNTS = Set.of("plannedTrips", "completedTrips", "completedStops");
    private final TenantAccess access;
    private final FleetOperatingData data;
    private final NamedParameterJdbcTemplate jdbc;
    private final FleetTrendExecution execution;
    private final FleetTrendEvidence evidence;

    FleetTrendController(TenantAccess access, FleetOperatingData data, NamedParameterJdbcTemplate jdbc,
                         FleetTrendExecution execution, FleetTrendEvidence evidence) {
        this.access = access;
        this.data = data;
        this.jdbc = jdbc;
        this.execution = execution;
        this.evidence = evidence;
    }

    @GetMapping
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Report report(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                  @RequestParam Kind kind, @RequestParam(defaultValue = "WEEKLY") Cadence cadence,
                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate through,
                  @RequestParam(defaultValue = "7") int bucket) {
        access.requireBranchPermission(user, tenantId, branchId, "analytics.view");
        access.requirePermission(user, tenantId, "fleet.view");
        var branch = data.scope(tenantId, branchId, user.id());
        var permissions = access.grantsFor(user, tenantId).permissionKeys();
        var today = LocalDate.now(branch.zone());
        var end = through == null ? today : through;
        if (end.isAfter(today) || bucket < 0 || bucket >= WINDOW_COUNT) {
            throw invalidPeriod();
        }
        var windows = windows(cadence, end);
        if (windows.getFirst().through().isBefore(LocalDate.of(1900, 1, 1))) throw invalidPeriod();
        boolean transport = permissions.contains("transport.view");
        var scope = new Scope(tenantId, branchId, null, branch.zone(), transport,
            permissions.contains("fleet_care.view"), permissions.contains("digital.view"),
            transport && permissions.contains("control_tower.view"));
        boolean driver = kind == Kind.DRIVER;
        var query = new Query(scope, driver, windows);
        var args = query.parameters();
        var names = jdbc.queryForObject("SELECT name,name_ar FROM branches WHERE tenant_id=:tenant AND id=:branch",
            args, (rs, row) -> new BranchName(rs.getString("name"), rs.getString("name_ar")));
        var subjects = jdbc.query("""
            SELECT id,code,name,kind FROM transport_resources
            WHERE tenant_id=:tenant AND branch_id=:branch AND kind=:kind ORDER BY code,id
            """, args, (rs, row) -> new Subject(rs.getObject("id", UUID.class), rs.getString("code"),
                rs.getString("name"), rs.getString("kind")));

        var keys = metricKeys(scope, driver);
        var points = new ArrayList<Map<String, Aggregate>>(WINDOW_COUNT);
        for (int i = 0; i < WINDOW_COUNT; i++) points.add(new HashMap<>());
        var selected = new HashMap<UUID, Map<String, Aggregate>>();
        var facts = new ArrayList<>(evidence.collect(query));
        if (transport) facts.addAll(execution.collect(query));
        for (var fact : facts) {
            if (fact.total() == null || !keys.contains(fact.key())) continue;
            points.get(fact.bucket()).computeIfAbsent(fact.key(), key -> new Aggregate()).add(fact);
            if (fact.bucket() == bucket) {
                selected.computeIfAbsent(fact.resourceId(), id -> new HashMap<>())
                    .computeIfAbsent(fact.key(), key -> new Aggregate()).add(fact);
            }
        }

        var trend = new ArrayList<Point>(WINDOW_COUNT);
        for (int i = 0; i < WINDOW_COUNT; i++) {
            trend.add(new Point(query.windows().get(i), cells(keys, points.get(i), !subjects.isEmpty())));
        }
        var rows = subjects.stream().map(subject -> new Row(subject.id(), subject.code(), subject.name(), subject.kind(),
            cells(keys, selected.getOrDefault(subject.id(), Map.of()), true))).toList();
        boolean samples = trend.stream().flatMap(point -> point.metrics().values().stream()).anyMatch(Cell::sampleData);
        return new Report(branch.zone().getId(), branch.currency(), today, names.name(), names.nameAr(), cadence,
            bucket, keys, trend, rows, samples);
    }

    private static List<Window> windows(Cadence cadence, LocalDate end) {
        var windows = new ArrayList<Window>(WINDOW_COUNT);
        for (int i = 0; i < WINDOW_COUNT; i++) {
            var period = cadence.endingOn(end);
            windows.add(new Window(period.from(), period.through()));
            end = period.from().minusDays(1);
        }
        Collections.reverse(windows);
        return windows;
    }

    private static ResponseStatusException invalidPeriod() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a valid trend period ending up to today");
    }

    private static List<String> metricKeys(Scope scope, boolean driver) {
        var keys = new ArrayList<String>();
        if (scope.transport()) keys.addAll(driver
            ? List.of("completedTrips", "completedStops", "onTimePickup", "onTimeDelivery")
            : List.of("completedTrips", "plannedTrips", "onTimeStopsPercent"));
        if (!driver) keys.add("distanceKm");
        if (!driver && scope.care()) keys.addAll(List.of("fuelLitres", "fuelEfficiency", "operatingCost"));
        if (scope.tracking()) keys.addAll(driver ? List.of("idleHours") : List.of("runningHours", "idleMinutes"));
        if (driver && scope.tracking() && scope.care()) keys.add("driverFuelEfficiency");
        if (driver && scope.digital()) keys.addAll(List.of("dutyCompliance", "preTripPassRate"));
        return keys;
    }

    private static Map<String, Cell> cells(List<String> keys, Map<String, Aggregate> values, boolean hasResources) {
        var result = new LinkedHashMap<String, Cell>();
        for (var key : keys) {
            var aggregate = values.get(key);
            if (aggregate != null) result.put(key, aggregate.cell());
            else if (hasResources && ACTIVITY_COUNTS.contains(key)) result.put(key, new Cell(BigDecimal.ZERO, 0, false));
        }
        return result;
    }

    private record BranchName(String name, String nameAr) {}

    private static final class Aggregate {
        private BigDecimal total = BigDecimal.ZERO;
        private BigDecimal weight;
        private int resources;
        private boolean sample;

        void add(Fact fact) {
            total = total.add(fact.total());
            if (fact.weight() != null) weight = weight == null ? fact.weight() : weight.add(fact.weight());
            resources++;
            sample |= fact.sample();
        }

        Cell cell() {
            var value = weight == null ? total : weight.signum() > 0 ? total.divide(weight, 2, RoundingMode.HALF_UP) : null;
            return new Cell(value, resources, sample);
        }
    }
}
