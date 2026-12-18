package com.tmsone.platform.fleet;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;

final class FleetPerformanceData {
    private FleetPerformanceData() {}

    enum Cadence {
        DAILY(1), WEEKLY(7), MONTHLY(30);

        private final int days;

        Cadence(int days) { this.days = days; }

        Period endingOn(LocalDate end) { return new Period(end.minusDays(days - 1), end); }
    }

    record Period(LocalDate from, LocalDate through) {}

    record Scope(UUID tenantId, UUID branchId, UUID resourceId, ZoneId zone,
                 boolean transport, boolean care, boolean digital, boolean tracking) {
        MapSqlParameterSource parameters(Period period) {
            return new MapSqlParameterSource()
                .addValue("tenant", tenantId)
                .addValue("branch", branchId)
                .addValue("resource", resourceId)
                .addValue("start", period.from().atStartOfDay(zone).toOffsetDateTime())
                .addValue("end", period.through().plusDays(1).atStartOfDay(zone).toOffsetDateTime())
                .addValue("from", period.from())
                .addValue("through", period.through());
        }
    }

    record Subject(UUID id, String code, String name, String kind, String defaultVehicle) {}
    record Metric(String key, String group, Number value, String unit, Integer sampleSize) {}
    record ExceptionEvent(String kind, OffsetDateTime at, String reference, String location, String source) {
        ExceptionEvent(String kind, OffsetDateTime at, String reference, String location) {
            this(kind, at, reference, location, "RECORDED");
        }
    }
    record Score(double value, List<String> dimensions) {}
    record Observation(List<Metric> metrics, List<ExceptionEvent> exceptions, List<String> actions,
                       List<String> vehicles, List<String> routes, Score score, Map<String, Integer> exceptionCounts,
                       boolean sampleData) {}
    record Report(Subject subject, String timezone, String currency, Cadence cadence,
                  Period currentPeriod, Period previousPeriod, Observation current, Observation previous) {}
}
