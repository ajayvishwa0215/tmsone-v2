package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.FleetOperatingData.*;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
class FleetFuelService {
    private static final Set<String> FUEL_TYPES = Set.of("DIESEL","PETROL","ADBLUE","OTHER");
    private static final Set<String> FILL_LEVELS = Set.of("FULL","PARTIAL","UNKNOWN");
    private static final BigDecimal LOW_EFFICIENCY = new BigDecimal("1.20");
    private static final BigDecimal HIGH_EFFICIENCY = new BigDecimal("8.00");
    private static final String FILL_HISTORY = """
        SELECT f.*, v.code AS vehicle_code, v.name AS vehicle_name, d.name AS driver_name, t.reference AS trip_reference
        FROM fleet_fuel_efficiency_history f
        JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(f.tenant_id,f.branch_id,f.vehicle_id)
        LEFT JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id)=(f.tenant_id,f.branch_id,f.driver_id)
        LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(f.tenant_id,f.branch_id,f.trip_id)
        WHERE f.tenant_id=? AND f.branch_id=?
        """;
    private static final RowMapper<ImportReceipt> IMPORT_ROW = (rs, row) -> new ImportReceipt(
        rs.getObject("id", UUID.class), rs.getString("provider"), rs.getString("statement_reference"),
        rs.getObject("from_date", LocalDate.class), rs.getObject("to_date", LocalDate.class), rs.getString("filename"),
        rs.getInt("posted_count"), rs.getInt("duplicate_count"), rs.getObject("created_at", OffsetDateTime.class));

    private final JdbcTemplate jdbc;
    private final FleetOperatingData data;
    private final FleetCostLedger ledger;

    FleetFuelService(JdbcTemplate jdbc, FleetOperatingData data, FleetCostLedger ledger) {
        this.jdbc = jdbc;
        this.data = data;
        this.ledger = ledger;
    }

    FuelContext context(Scope scope) {
        List<Driver> drivers = jdbc.query("""
            SELECT id,code,name FROM transport_resources WHERE tenant_id=? AND branch_id=? AND kind='DRIVER' ORDER BY name
            """, (rs, row) -> new Driver(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3)), scope.tenant(), scope.branch());
        List<Trip> trips = jdbc.query("""
            SELECT id,reference,vehicle_id,driver_id,helper_id FROM transport_trips
            WHERE tenant_id=? AND branch_id=? AND vehicle_id IS NOT NULL AND status NOT IN ('DRAFT','CANCELLED')
            ORDER BY created_at DESC
            """, (rs, row) -> new Trip(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class),
                rs.getObject(4, UUID.class), rs.getObject(5, UUID.class)), scope.tenant(), scope.branch());
        List<FuelAsset> vehicles = data.assets(scope).stream().map(asset -> new FuelAsset(asset.id(), asset.code(), asset.name(),
            asset.kind(), asset.odometerKm())).toList();
        return new FuelContext(vehicles, drivers, trips, scope.currency(), scope.zone().getId(), LOW_EFFICIENCY, HIGH_EFFICIENCY);
    }

    List<Fill> fills(Scope scope, UUID vehicleId, LocalDate from, LocalDate to) {
        if (vehicleId != null) data.asset(scope, vehicleId);
        validatePeriod(from, to);
        return jdbc.query(FILL_HISTORY + """
            AND f.vehicle_id=coalesce(CAST(? AS uuid),f.vehicle_id) AND f.filled_at >= ? AND f.filled_at < ?
            ORDER BY f.filled_at DESC,f.created_at DESC
            """, FILL_ROW, scope.tenant(), scope.branch(), vehicleId, scope.dayStart(from), scope.dayStart(to.plusDays(1)));
    }

    FuelConsumption consumption(Scope scope, UUID vehicleId, String period) {
        if (vehicleId != null) data.asset(scope, vehicleId);
        LocalDate today = LocalDate.now(scope.zone());
        LocalDate from = switch (period) {
            case "7d" -> today.minusDays(6);
            case "30d" -> today.minusDays(29);
            case "12m" -> today.withDayOfMonth(1).minusMonths(11);
            default -> throw invalid("Choose a fuel consumption period of 7 days, 30 days or 12 months");
        };
        boolean monthly = period.equals("12m");
        Map<LocalDate, FuelConsumptionPoint> recorded = jdbc.query("""
            SELECT CAST(date_trunc(?,filled_at AT TIME ZONE ?) AS date) AS bucket, sum(litres) AS litres, count(*) AS fills
            FROM fleet_fuel_fills
            WHERE tenant_id=? AND branch_id=? AND fuel_type <> 'ADBLUE' AND filled_at >= ? AND filled_at < ?
              AND (CAST(? AS uuid) IS NULL OR vehicle_id=?)
            GROUP BY 1
            """, rs -> {
                Map<LocalDate, FuelConsumptionPoint> points = new HashMap<>();
                while (rs.next()) {
                    var date = rs.getObject("bucket", LocalDate.class);
                    points.put(date, new FuelConsumptionPoint(date, rs.getBigDecimal("litres"), rs.getLong("fills")));
                }
                return points;
            }, monthly ? "month" : "day", scope.zone().getId(), scope.tenant(), scope.branch(),
            scope.dayStart(from), scope.dayStart(today.plusDays(1)), vehicleId, vehicleId);
        var points = new ArrayList<FuelConsumptionPoint>();
        for (LocalDate date = from; !date.isAfter(today); date = monthly ? date.plusMonths(1) : date.plusDays(1)) {
            points.add(recorded.getOrDefault(date, new FuelConsumptionPoint(date, BigDecimal.ZERO, 0)));
        }
        return new FuelConsumption(period, from, today, points);
    }

    FuelConsumptionFills consumptionFills(Scope scope, UUID vehicleId, LocalDate from, LocalDate to, int page) {
        if (page < 1) throw invalid("Choose a positive page number");
        int size = 25;
        List<ConsumptionFill> rows = consumptionFillRows(scope, vehicleId, from, to, size + 1, (page - 1L) * size);
        boolean hasNext = rows.size() > size;
        return new FuelConsumptionFills(hasNext ? rows.subList(0, size) : rows, hasNext);
    }

    List<ConsumptionFill> consumptionFillRows(Scope scope, UUID vehicleId, LocalDate from, LocalDate to, int limit, long offset) {
        validatePeriod(from, to);
        if (to.isAfter(from.plusYears(1)) || to.isAfter(LocalDate.now(scope.zone()))) {
            throw invalid("Choose a fuel consumption period of up to one year ending today or earlier");
        }
        if (vehicleId != null) data.asset(scope, vehicleId);
        return jdbc.query("""
            SELECT f.id,f.filled_at,f.litres,f.fuel_type,f.total_amount,f.receipt_reference,v.code,t.reference
            FROM fleet_fuel_fills f
            JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(f.tenant_id,f.branch_id,f.vehicle_id)
            LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(f.tenant_id,f.branch_id,f.trip_id)
            WHERE f.tenant_id=? AND f.branch_id=? AND f.fuel_type <> 'ADBLUE' AND f.filled_at >= ? AND f.filled_at < ?
              AND (CAST(? AS uuid) IS NULL OR f.vehicle_id=?)
            ORDER BY f.filled_at DESC,f.created_at DESC,f.id DESC
            LIMIT ? OFFSET ?
            """, (rs, index) -> new ConsumptionFill(rs.getObject("id", UUID.class), rs.getObject("filled_at", OffsetDateTime.class),
                rs.getBigDecimal("litres"), rs.getString("fuel_type"), rs.getBigDecimal("total_amount"),
                rs.getString("receipt_reference"), rs.getString("code"), rs.getString("reference")),
            scope.tenant(), scope.branch(), scope.dayStart(from), scope.dayStart(to.plusDays(1)),
            vehicleId, vehicleId, limit, offset);
    }

    record FuelConsumption(String period, LocalDate from, LocalDate to, List<FuelConsumptionPoint> points) { }
    record FuelConsumptionPoint(LocalDate date, BigDecimal litres, long fills) { }
    record FuelConsumptionFills(List<ConsumptionFill> rows, boolean hasNext) { }
    record ConsumptionFill(UUID id, OffsetDateTime filledAt, BigDecimal litres, String fuelType,
                           BigDecimal totalAmount, String receiptReference, String vehicleCode, String tripReference) { }

    @Transactional
    public Fill create(Scope scope, FillInput request) {
        data.lockBranch(scope);
        return find(scope, insertFill(scope, request, null, false));
    }

    @Transactional
    public Fill review(Scope scope, UUID fillId, ReviewInput request) {
        int count = jdbc.update("""
            UPDATE fleet_fuel_fills SET review_state=?, review_notes=?, reviewed_at=now()
            WHERE tenant_id=? AND branch_id=? AND id=?
            """, request.state(), request.notes().strip(), scope.tenant(), scope.branch(), fillId);
        if (count == 0) throw missing("Fuel transaction was not found in this branch");
        data.audit(scope, "fleet.fuel.reviewed", "fleet_fuel_fill", fillId);
        return find(scope, fillId);
    }

    @Transactional
    public Meter reconcile(Scope scope, OdometerInput request) {
        data.lockBranch(scope);
        Meter meter = data.recordMeter(scope, request.vehicleId(), pastTime(scope, request.measuredAt()),
            request.odometerKm(), request.source(), request.reference(), request.notes(), request.previousOdometerKm());
        data.audit(scope, "fleet.odometer.reconciled", "fleet_odometer_reading", meter.id());
        return meter;
    }

    List<ImportReceipt> imports(Scope scope) {
        return jdbc.query("SELECT * FROM fleet_fuel_imports WHERE tenant_id=? AND branch_id=? ORDER BY created_at DESC",
            IMPORT_ROW, scope.tenant(), scope.branch());
    }

    @Transactional
    public ImportReceipt importCsv(Scope scope, String provider, String reference, LocalDate from, LocalDate to, MultipartFile file) {
        validatePeriod(from, to);
        validateText(provider, 120, true, "Fuel card provider");
        validateText(reference, 120, true, "Statement reference");
        List<FuelCardCsv.Row> rawRows = FuelCardCsv.read(file);
        data.lockBranch(scope);
        List<ImportRow> rows = rawRows.stream().map(row -> readRow(scope, row, provider.strip(), from, to))
            .sorted(Comparator.comparing(row -> row.fill().filledAt())).toList();

        try {
            return writeStatement(scope,provider.strip(),reference.strip(),from,to,file,rows,true);
        } catch (StatementRowFailure failure) {
            throw invalid("CSV record " + failure.row() + " — " + failure.getCause().getReason());
        }
    }

    ImportReceipt writeStatement(Scope scope, String provider, String reference, LocalDate from, LocalDate to,
                                 MultipartFile file, List<ImportRow> rows, boolean skipDuplicates) {
        UUID id;
        try {
            id = jdbc.queryForObject("""
                INSERT INTO fleet_fuel_imports(tenant_id,branch_id,provider,statement_reference,from_date,to_date,filename)
                VALUES (?,?,?,?,?,?,?) RETURNING id
                """, UUID.class, scope.tenant(), scope.branch(), provider, reference, from, to, fileLabel(file));
        } catch (DuplicateKeyException error) {
            throw conflict("This provider and statement reference already exist");
        }

        int posted = 0;
        for (ImportRow row : rows) {
            try {
                if (insertFill(scope, row.fill(), id, skipDuplicates) != null) posted++;
            } catch (ResponseStatusException error) {
                throw new StatementRowFailure(row.number(),error);
            }
        }
        ImportReceipt receipt = jdbc.queryForObject("""
            UPDATE fleet_fuel_imports SET posted_count=?, duplicate_count=?
            WHERE id=? AND tenant_id=? AND branch_id=? RETURNING *
            """, IMPORT_ROW, posted, rows.size() - posted, id, scope.tenant(), scope.branch());
        data.audit(scope, "fleet.fuel.statement_imported", "fleet_fuel_import", id);
        return receipt;
    }

    private UUID insertFill(Scope scope, FillInput input, UUID importId, boolean skipDuplicate) {
        validateFill(input);
        Asset vehicle = data.asset(scope, input.vehicleId());
        if (!"VEHICLE".equals(vehicle.kind())) throw invalid("Fuel transactions require a powered vehicle");
        OffsetDateTime at = pastTime(scope, input.filledAt());
        String source = input.source().strip();
        String receipt = clean(input.receiptReference());
        if (receipt != null && hasReceipt(scope,vehicle.id(),source,receipt)) {
            if (skipDuplicate) return null;
            throw conflict("A fuel transaction with this source and receipt already exists for the vehicle");
        }

        UUID driver = input.driverId();
        if (input.tripId() != null) {
            Trip trip = jdbc.query("""
                SELECT id,reference,vehicle_id,driver_id,helper_id FROM transport_trips
                WHERE tenant_id=? AND branch_id=? AND id=? AND status NOT IN ('CANCELLED','DRAFT')
                """, (rs, row) -> new Trip(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class),
                    rs.getObject(4, UUID.class), rs.getObject(5, UUID.class)), scope.tenant(), scope.branch(), input.tripId())
                .stream().findFirst().orElseThrow(() -> missing("Trip was not found in this branch"));
            if (!vehicle.id().equals(trip.vehicleId())) throw invalid("Trip is assigned to a different vehicle");
            if (driver != null && !driver.equals(trip.driverId()) && !driver.equals(trip.helperId())) {
                throw invalid("Driver or helper must be assigned to the selected trip");
            }
            if (driver == null) driver = trip.driverId();
        }
        if (driver != null && !Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM transport_resources WHERE tenant_id=? AND branch_id=? AND id=? AND kind='DRIVER')
            """, Boolean.class, scope.tenant(), scope.branch(), driver))) {
            throw missing("Driver was not found in this branch");
        }

        BigDecimal total = input.litres().multiply(input.pricePerLitre()).setScale(2, RoundingMode.HALF_UP);
        data.recordMeter(scope, vehicle.id(), at, input.odometerKm(), importId == null ? "FUEL" : "FUEL_CARD", receipt, null, null);
        UUID id = jdbc.queryForObject("""
            INSERT INTO fleet_fuel_fills(tenant_id,branch_id,vehicle_id,trip_id,driver_id,import_id,filled_at,fuel_type,fill_level,
                litres,price_per_litre,total_amount,odometer_km,source,receipt_reference,notes)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) RETURNING id
            """, UUID.class, scope.tenant(), scope.branch(), vehicle.id(), input.tripId(), driver, importId, at,
            input.fuelType(), input.fillLevel(), input.litres(), input.pricePerLitre(), total, input.odometerKm(), source, receipt, clean(input.notes()));
        ledger.record(scope.tenant(), scope.branch(), vehicle.id(), input.tripId(), "FUEL", input.filledAt().toLocalDate(), total,
            "FUEL_TRANSACTION", id, receipt == null ? "Fuel · " + vehicle.code() : receipt);
        data.audit(scope, "fleet.fuel.recorded", "fleet_fuel_fill", id);
        return id;
    }

    private ImportRow readRow(Scope scope, FuelCardCsv.Row row, String provider, LocalDate from, LocalDate to) {
        try {
            UUID vehicle = resourceByCode(scope, row.value("vehicle_registration"), "VEHICLE");
            String tripReference = clean(row.value("trip_reference"));
            UUID trip = tripReference == null ? null : jdbc.query("""
                SELECT id FROM transport_trips WHERE tenant_id=? AND branch_id=? AND lower(reference)=lower(?)
                """, (rs, number) -> rs.getObject(1, UUID.class), scope.tenant(), scope.branch(), tripReference).stream().findFirst()
                .orElseThrow(() -> invalid("Trip reference was not found in this branch"));
            String driverCode = clean(row.value("driver_code"));
            UUID driver = driverCode == null ? null : resourceByCode(scope, driverCode, "DRIVER");
            LocalDateTime time = LocalDateTime.parse(row.value("transaction_at").replace(' ', 'T'));
            if (time.toLocalDate().isBefore(from) || time.toLocalDate().isAfter(to)) throw invalid("Transaction is outside the statement dates");
            String level = row.value("fill_level").toUpperCase(Locale.ROOT);
            validateText(row.value("receipt_reference"), 120, true, "Receipt reference");
            FillInput fill = new FillInput(vehicle, trip, driver, time, row.value("fuel_type").toUpperCase(Locale.ROOT),
                level.isBlank() ? "UNKNOWN" : level, new BigDecimal(row.value("litres")), new BigDecimal(row.value("price_per_litre")),
                Long.parseLong(row.value("odometer_km")), provider, row.value("receipt_reference"), row.value("notes"));
            validateFill(fill);
            return new ImportRow(row.number(), fill);
        } catch (DateTimeException | NumberFormatException error) {
            throw invalid("CSV record " + row.number() + " has an invalid date, quantity, price or odometer");
        } catch (ResponseStatusException error) {
            throw invalid("CSV record " + row.number() + " — " + error.getReason());
        }
    }

    boolean hasReceipt(Scope scope, UUID vehicle, String provider, String receipt) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM fleet_fuel_fills WHERE tenant_id=? AND branch_id=? AND vehicle_id=?
                AND lower(source)=lower(?) AND lower(receipt_reference)=lower(?))
            """, Boolean.class, scope.tenant(), scope.branch(), vehicle, provider, receipt));
    }

    UUID resourceByCode(Scope scope, String code, String kind) {
        return jdbc.query("""
            SELECT id FROM transport_resources WHERE tenant_id=? AND branch_id=? AND kind=? AND lower(code)=lower(?)
            """, (rs, row) -> rs.getObject(1, UUID.class), scope.tenant(), scope.branch(), kind, code).stream().findFirst()
            .orElseThrow(() -> invalid("Unrecognized " + kind.toLowerCase(Locale.ROOT) + " code in this branch"));
    }

    Fill find(Scope scope, UUID id) {
        return jdbc.query(FILL_HISTORY + " AND f.id=?", FILL_ROW, scope.tenant(), scope.branch(), id)
            .stream().findFirst().orElseThrow(() -> missing("Fuel transaction was not found in this branch"));
    }

    private static final RowMapper<Fill> FILL_ROW = (rs, row) -> {
        long odometer = rs.getLong("odometer_km");
        String type = rs.getString("fuel_type");
        BigDecimal litres = rs.getBigDecimal("litres");
        boolean comparable = rs.getBoolean("comparable");
        Long distance = comparable ? rs.getObject("interval_km", Long.class) : null;
        BigDecimal intervalLitres = comparable ? rs.getBigDecimal("interval_litres") : null;
        BigDecimal efficiency = rs.getBigDecimal("efficiency");
        String analysis = rs.getBoolean("efficiency_variance")
            ? "VARIANCE" : efficiency == null ? "INSUFFICIENT_BASELINE" : "WITHIN_RANGE";
        return new Fill(rs.getObject("id", UUID.class), rs.getObject("vehicle_id", UUID.class), rs.getString("vehicle_code"),
            rs.getString("vehicle_name"), rs.getObject("trip_id", UUID.class), rs.getString("trip_reference"),
            rs.getObject("driver_id", UUID.class), rs.getString("driver_name"), rs.getObject("filled_at", OffsetDateTime.class),
            type, rs.getString("fill_level"), litres, rs.getBigDecimal("price_per_litre"), rs.getBigDecimal("total_amount"),
            odometer, distance, intervalLitres, efficiency, rs.getString("source"), rs.getString("receipt_reference"), rs.getString("notes"),
            analysis, rs.getString("review_state"), rs.getString("review_notes"));
    };

    static void validatePeriod(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from) || to.isAfter(from.plusYears(10))) {
            throw invalid("Choose a valid reporting period of up to 10 years");
        }
    }

    static OffsetDateTime pastTime(Scope scope, LocalDateTime time) {
        OffsetDateTime at = scope.timestamp(time);
        if (at.isAfter(OffsetDateTime.now().plusMinutes(5))) throw invalid("Use a transaction or reading time that has already occurred");
        return at;
    }

    private static void validateFill(FillInput fill) {
        if (!validFuelType(fill.fuelType()) || !validFillLevel(fill.fillLevel())) throw invalid("Select a fuel type and fill level");
        validateText(fill.source(), 120, true, "Source or card provider");
        validateText(fill.receiptReference(), 120, false, "Receipt reference");
        validateText(fill.notes(), 2000, false, "Notes");
        if (!validOdometer(fill.odometerKm()) || !validLitres(fill.litres()) || !validPrice(fill.pricePerLitre())) {
            throw invalid("Fuel quantity, unit price or odometer is outside the supported range");
        }
    }

    static boolean validFuelType(String value) { return FUEL_TYPES.contains(value); }
    static boolean validFillLevel(String value) { return FILL_LEVELS.contains(value); }
    static boolean validOdometer(long kilometres) { return kilometres >= 0 && kilometres <= 100_000_000; }
    static boolean validLitres(BigDecimal value) {
        return value.signum() > 0 && value.compareTo(new BigDecimal("1000000")) <= 0
            && value.stripTrailingZeros().scale() <= 3;
    }
    static boolean validPrice(BigDecimal value) {
        return value.signum() >= 0 && value.compareTo(new BigDecimal("100000")) <= 0
            && value.stripTrailingZeros().scale() <= 4;
    }

    static void validateText(String value, int max, boolean required, String label) {
        if (required && clean(value) == null || value != null && value.length() > max) throw invalid(label + " is missing or too long");
    }

    private static String fileLabel(MultipartFile file) {
        String path = file.getOriginalFilename();
        if (path == null) return "statement.csv";
        String name = path.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("\\p{Cntrl}", "");
        if (name.isBlank()) return "statement.csv";
        return name.length() <= 180 ? name : name.substring(0, 180);
    }

    record Driver(UUID id, String code, String name) { }
    record FuelAsset(UUID id, String code, String name, String kind, Long odometerKm) { }
    record Trip(UUID id, String reference, UUID vehicleId, UUID driverId, UUID helperId) { }
    record FuelContext(List<FuelAsset> vehicles, List<Driver> drivers, List<Trip> trips, String currency, String timezone,
                       BigDecimal lowEfficiency, BigDecimal highEfficiency) { }
    record Fill(UUID id, UUID vehicleId, String vehicleCode, String vehicleName, UUID tripId, String tripReference,
                UUID driverId, String driverName, OffsetDateTime filledAt, String fuelType, String fillLevel, BigDecimal litres,
                BigDecimal pricePerLitre, BigDecimal totalAmount, long odometerKm, Long distanceKm, BigDecimal intervalLitres, BigDecimal kmPerLitre,
                String source, String receiptReference, String notes, String analysis, String reviewState, String reviewNotes) { }
    record ImportReceipt(UUID id, String provider, String statementReference, LocalDate fromDate, LocalDate toDate,
                         String filename, int postedCount, int duplicateCount, OffsetDateTime createdAt) { }
    record ImportRow(int number, FillInput fill) { }
    static final class StatementRowFailure extends RuntimeException {
        private final int row;
        StatementRowFailure(int row, ResponseStatusException cause) {
            super(cause);
            this.row = row;
        }
        int row() { return row; }
        @Override public synchronized ResponseStatusException getCause() {
            return (ResponseStatusException)super.getCause();
        }
    }

    record FillInput(@NotNull UUID vehicleId, UUID tripId, UUID driverId, @NotNull LocalDateTime filledAt,
                     @NotBlank @Pattern(regexp = "DIESEL|PETROL|ADBLUE|OTHER") String fuelType,
                     @NotBlank @Pattern(regexp = "FULL|PARTIAL|UNKNOWN") String fillLevel,
                     @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 7, fraction = 3) BigDecimal litres,
                     @NotNull @DecimalMin("0") @Digits(integer = 6, fraction = 4) BigDecimal pricePerLitre,
                     @NotNull @Min(0) @Max(100000000) Long odometerKm, @NotBlank @Size(max = 120) String source,
                     @Size(max = 120) String receiptReference, @Size(max = 2000) String notes) { }
    record OdometerInput(@NotNull UUID vehicleId, @NotNull LocalDateTime measuredAt,
                         @NotNull @Min(0) @Max(100000000) Long odometerKm, @Min(0) @Max(100000000) Long previousOdometerKm,
                         @NotBlank @Pattern(regexp = "FUEL_CARD|DRIVER_APP|WORKSHOP|MANUAL_VERIFIED") String source,
                         @NotBlank @Size(max = 180) String reference, @Size(max = 2000) String notes) { }
    record ReviewInput(@NotBlank @Pattern(regexp = "ACCEPTED|INVESTIGATE") String state, @NotBlank @Size(max = 2000) String notes) { }
}
