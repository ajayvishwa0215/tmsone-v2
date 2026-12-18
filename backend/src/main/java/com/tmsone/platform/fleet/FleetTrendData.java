package com.tmsone.platform.fleet;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;

final class FleetTrendData {
    private FleetTrendData() {}

    enum Kind { VEHICLE, DRIVER }

    record Window(LocalDate from, LocalDate through) {}

    // A weighted fact carries its numerator and denominator separately for fleet totals.
    record Fact(int bucket, UUID resourceId, String key, BigDecimal total, BigDecimal weight, boolean sample) {}

    record Query(FleetPerformanceData.Scope scope, boolean driver, List<Window> windows) {
        MapSqlParameterSource parameters() {
            var params = new MapSqlParameterSource()
                .addValue("tenant", scope.tenantId())
                .addValue("branch", scope.branchId())
                .addValue("zone", scope.zone().getId())
                .addValue("kind", driver ? Kind.DRIVER.name() : Kind.VEHICLE.name());
            for (int i = 0; i < windows.size(); i++) {
                params.addValue("from" + i, windows.get(i).from());
                params.addValue("through" + i, windows.get(i).through());
            }
            return params;
        }

        String windowsSql() {
            return IntStream.range(0, windows.size())
                .mapToObj(i -> "(" + i + ", CAST(:from" + i + " AS date), CAST(:through" + i + " AS date))")
                .collect(Collectors.joining(", ", "VALUES ", ""));
        }
    }

    record Subject(UUID id, String code, String name, String kind) {}
    record Cell(BigDecimal value, int resources, boolean sampleData) {}
    record Point(Window period, Map<String, Cell> metrics) {}
    record Row(UUID id, String code, String name, String kind, Map<String, Cell> metrics) {}
    record Report(String timezone, String currency, LocalDate businessDate, String branchName, String branchNameAr,
                  FleetPerformanceData.Cadence cadence, int selectedBucket, List<String> metrics,
                  List<Point> trend, List<Row> rows, boolean sampleData) {}
}
