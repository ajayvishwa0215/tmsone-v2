package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.FleetOperatingData.*;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class FleetLifecycleService {
    private final FleetOperatingData data;
    private final JdbcTemplate jdbc;
    private final FleetCostLedger ledger;

    FleetLifecycleService(FleetOperatingData data, JdbcTemplate jdbc, FleetCostLedger ledger) {
        this.data = data;
        this.jdbc = jdbc;
        this.ledger = ledger;
    }

    LifecycleContext context(Scope scope) {
        return new LifecycleContext(data.assets(scope), scope.currency(), scope.zone().getId());
    }

    LifecycleReport report(Scope scope, UUID vehicleId, LocalDate from, LocalDate to) {
        FleetFuelService.validatePeriod(from, to);
        Asset asset = data.asset(scope, vehicleId);
        List<Entry> entries = jdbc.query("""
            SELECT e.id,e.category,e.incurred_on,e.amount,e.source_type,e.source_id,e.reference,t.reference AS trip_reference
            FROM fleet_cost_entries e LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(e.tenant_id,e.branch_id,e.trip_id)
            WHERE e.tenant_id=? AND e.branch_id=? AND e.vehicle_id=? AND e.incurred_on BETWEEN ? AND ?
            ORDER BY e.incurred_on DESC,e.created_at DESC,e.id
            """, (rs, row) -> new Entry(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, LocalDate.class),
                rs.getBigDecimal(4), rs.getString(5), rs.getObject(6, UUID.class), rs.getString(7), rs.getString(8)),
            scope.tenant(), scope.branch(), vehicleId, from, to);
        Map<String, BigDecimal> categories = new LinkedHashMap<>();
        BigDecimal operating = BigDecimal.ZERO;
        for (Entry entry : entries) {
            categories.merge(entry.category(), entry.amount(), BigDecimal::add);
            operating = operating.add(entry.amount());
        }
        BigDecimal purchase = asset.acquisitionCost() != null && asset.inServiceDate() != null
            && !asset.inServiceDate().isBefore(from) && !asset.inServiceDate().isAfter(to) ? asset.acquisitionCost() : BigDecimal.ZERO;
        OffsetDateTime start = scope.dayStart(from);
        OffsetDateTime end = scope.dayStart(to.plusDays(1));
        Meter beginning = data.firstInWindow(scope, vehicleId, start, end);
        Meter ending = data.lastBefore(scope, vehicleId, end, false);
        Long kilometres = beginning != null && ending != null && ending.measuredAt().isAfter(beginning.measuredAt())
            ? ending.kilometres() - beginning.kilometres() : null;
        BigDecimal operatingPerKm = kilometres != null && kilometres > 0
            ? operating.divide(BigDecimal.valueOf(kilometres), 2, RoundingMode.HALF_UP) : null;
        Trips trips = jdbc.queryForObject("""
            SELECT count(*) FILTER (WHERE status IN ('DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED')),
                   count(*) FILTER (WHERE status='CLOSED')
            FROM transport_trips WHERE tenant_id=? AND branch_id=? AND (vehicle_id=? OR trailer_id=?)
              AND planned_dispatch_at >= ? AND planned_dispatch_at < ?
            """, (rs, row) -> new Trips(rs.getLong(1), rs.getLong(2)), scope.tenant(), scope.branch(), vehicleId,
            vehicleId, from.atStartOfDay(), to.plusDays(1).atStartOfDay());
        return new LifecycleReport(asset, from, to, scope.currency(), operating, purchase, operating.add(purchase), kilometres,
            operatingPerKm, beginning, ending, trips, categories, entries);
    }

    @Transactional
    public UUID expense(Scope scope, Expense request) {
        data.lockBranch(scope);
        Asset asset = data.asset(scope, request.vehicleId());
        if (request.incurredOn().isAfter(LocalDate.now(scope.zone()))) throw invalid("Use the date the cost was incurred");
        UUID id = UUID.randomUUID();
        ledger.record(scope.tenant(), scope.branch(), asset.id(), request.category(), request.incurredOn(), request.amount(),
            "MANUAL_ASSET_COST", id, request.reference().strip());
        data.audit(scope, "fleet.asset.cost_recorded", "fleet_cost_entry", id);
        return id;
    }

    record LifecycleContext(List<Asset> vehicles, String currency, String timezone) { }
    record Entry(UUID id, String category, LocalDate incurredOn, BigDecimal amount, String sourceType,
                 UUID sourceId, String reference, String tripReference) { }
    record Trips(long active, long closed) { }
    record LifecycleReport(Asset vehicle, LocalDate from, LocalDate to, String currency, BigDecimal operatingCost,
                           BigDecimal acquisitionCost, BigDecimal totalRecordedCost, Long observedKilometres,
                           BigDecimal operatingCostPerKm, Meter firstReading, Meter lastReading, Trips trips,
                           Map<String, BigDecimal> byCategory, List<Entry> entries) { }
    record Expense(@NotNull UUID vehicleId, @NotNull LocalDate incurredOn,
                   @NotBlank @Pattern(regexp = "OWNERSHIP|OTHER") String category,
                   @NotNull @DecimalMin("0.01") @Digits(integer = 14, fraction = 2) BigDecimal amount,
                   @NotBlank @Size(max = 240) String reference) { }
}
