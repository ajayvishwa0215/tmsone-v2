package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.FleetOperatingData.*;
import static com.tmsone.platform.fleet.FuelDepotData.*;

import jakarta.validation.constraints.DecimalMax;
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
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class FuelDepotService {
    static final String OWNED_DEPOT = "OWNED_DEPOT";
    private static final BigDecimal MAX_ISSUE = new BigDecimal("1000000");
    private static final String FUEL_TYPES = "DIESEL|PETROL|ADBLUE|OTHER";

    private final FleetOperatingData operating;
    private final FuelDepotData depot;
    private final FleetFuelService fuel;

    FuelDepotService(FleetOperatingData operating, FuelDepotData depot, FleetFuelService fuel) {
        this.operating = operating;
        this.depot = depot;
        this.fuel = fuel;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Workspace workspace(Scope scope, LocalDate from, LocalDate to, UUID tankId, Kind kind, int limit, int offset) {
        LocalDate businessDate = LocalDate.now(scope.zone());
        LocalDate end = to == null ? businessDate : to;
        LocalDate start = from == null ? end.minusDays(29) : from;
        if (end.isBefore(start) || end.isAfter(businessDate) || ChronoUnit.DAYS.between(start, end) > 365) {
            throw invalid("Choose an activity range of up to 366 days ending today or earlier");
        }
        if (limit < 1 || limit > 100 || offset < 0) throw invalid("Invalid activity page");
        if (tankId != null) depot.tank(scope, tankId);
        return new Workspace(depot.tanks(scope), depot.pumps(scope), depot.events(scope, start, end, tankId, kind, limit, offset),
            businessDate, scope.zone().getId(), scope.currency(), start, end);
    }

    @Transactional
    public Tank addTank(Scope scope, NewTank request) {
        operating.lockBranch(scope);
        try {
            UUID id = depot.insertTank(scope, code(request.code()), request.name().strip(), clean(request.location()),
                request.fuelType(), request.capacityLitres());
            operating.audit(scope, "fleet.fuel.tank_created", "fleet_fuel_tank", id);
            return depot.tank(scope, id);
        } catch (DuplicateKeyException failure) {
            throw conflict("This tank code already exists in the branch");
        }
    }

    @Transactional
    public Tank editTank(Scope scope, UUID id, TankEdit request) {
        operating.lockBranch(scope);
        Tank tank = depot.tank(scope, id);
        if (tank.version() != request.version()) throw conflict("Reload the tank before changing its settings");
        if (request.capacityLitres().compareTo(tank.stockLitres()) < 0) throw conflict("Capacity cannot be lower than current stock");
        if (!request.active() && (tank.stockLitres().signum() > 0 || depot.hasActivePumps(scope, id))) {
            throw conflict("A tank can be deactivated once its stock is zero and its pumps are inactive");
        }
        depot.editTank(scope, id, request.name().strip(), clean(request.location()), request.capacityLitres(), request.active());
        operating.audit(scope, "fleet.fuel.tank_updated", "fleet_fuel_tank", id);
        return depot.tank(scope, id);
    }

    @Transactional
    public Pump addPump(Scope scope, NewPump request) {
        operating.lockBranch(scope);
        Tank tank = depot.tank(scope, request.tankId());
        if (!tank.active()) throw conflict("Select an active fuel tank");
        try {
            UUID id = depot.insertPump(scope, tank.id(), code(request.code()), request.name().strip(), request.meterLitres());
            operating.audit(scope, "fleet.fuel.pump_created", "fleet_fuel_pump", id);
            return depot.pump(scope, id);
        } catch (DuplicateKeyException failure) {
            throw conflict("This pump code already exists in the branch");
        }
    }

    @Transactional
    public Pump editPump(Scope scope, UUID id, PumpEdit request) {
        operating.lockBranch(scope);
        Pump pump = depot.pump(scope, id);
        if (pump.version() != request.version()) throw conflict("Reload the pump before changing its settings");
        if (request.active() && !depot.tank(scope, pump.tankId()).active()) throw conflict("Activate the linked tank first");
        depot.editPump(scope, id, request.name().strip(), request.active());
        operating.audit(scope, "fleet.fuel.pump_updated", "fleet_fuel_pump", id);
        return depot.pump(scope, id);
    }

    @Transactional
    public Activity post(Scope scope, PostEvent request) {
        operating.lockBranch(scope);
        String fingerprint = fingerprint(request);
        SavedRequest prior = depot.savedRequest(scope, request.requestId());
        if (prior != null) {
            if (!prior.fingerprint().equals(fingerprint)) throw conflict("This posting request was already used with different details");
            return depot.event(scope, prior.id());
        }

        Tank tank = depot.tank(scope, request.tankId());
        if (!tank.active()) throw conflict("Select an active fuel tank");
        OffsetDateTime at = scope.timestamp(request.occurredAt());
        if (at.isAfter(OffsetDateTime.now())) throw invalid("Choose a transaction time that has already occurred");
        OffsetDateTime latest = depot.latestEvent(scope, tank.id());
        if (latest != null && at.isBefore(latest)) throw conflict("The transaction time cannot precede the latest posting for this tank");
        boolean usesPump = request.eventType() == Kind.ISSUE || request.eventType() == Kind.METER_RECONCILIATION;
        if (usesPump != (request.pumpId() != null)) throw invalid("Choose a pump only for dispensing or pump reconciliation");
        Pump pump = usesPump ? depot.pump(scope, request.pumpId()) : null;
        if (pump != null && (!pump.active() || !pump.tankId().equals(tank.id()))) {
            throw invalid("Choose an active pump linked to this tank");
        }
        String reference = request.reference().strip();
        String notes = clean(request.notes());
        var posting = switch (request.eventType()) {
            case RECEIPT -> receipt(tank, request);
            case ISSUE -> issue(scope, tank, pump, request, reference, notes);
            case STOCK_RECONCILIATION -> stock(tank, request, notes);
            case METER_RECONCILIATION -> meter(tank, pump, request, notes);
        };

        BigDecimal delta = posting.afterStock().subtract(tank.stockLitres());
        BigDecimal value = posting.price() == null ? BigDecimal.ZERO
            : delta.multiply(posting.price()).setScale(2, RoundingMode.HALF_UP);
        UUID id;
        try {
            id = depot.insertEvent(scope, new Entry(tank.id(), request.pumpId(), request.eventType(), at, reference,
                request.requestId(), fingerprint, tank.stockLitres(), posting.afterStock(), pump == null ? null : pump.meterLitres(),
                posting.afterMeter(), posting.price(), value, posting.fill(), notes));
        } catch (DuplicateKeyException failure) {
            throw conflict("This reference has already been posted for this tank and activity");
        }
        if (request.eventType() != Kind.METER_RECONCILIATION) {
            depot.updateStock(scope, tank.id(), posting.afterStock(), posting.average());
        }
        if (pump != null) depot.updateMeter(scope, pump.id(), posting.afterMeter());
        operating.audit(scope, "fleet.fuel.depot_" + request.eventType().name().toLowerCase(Locale.ROOT),
            "fleet_fuel_depot_event", id);
        return depot.event(scope, id);
    }

    private static Posting receipt(Tank tank, PostEvent request) {
        if (request.receiptLitres() == null || request.unitPrice() == null) throw invalid("Enter the received litres and unit cost");
        BigDecimal next = tank.stockLitres().add(request.receiptLitres());
        checkStock(tank, next);
        BigDecimal remainingValue = tank.averageUnitCost() == null ? BigDecimal.ZERO
            : tank.stockLitres().multiply(tank.averageUnitCost());
        BigDecimal nextAverage = remainingValue.add(request.receiptLitres().multiply(request.unitPrice()))
            .divide(next, 4, RoundingMode.HALF_UP);
        return new Posting(next, null, request.unitPrice(), nextAverage, null);
    }

    private Posting issue(Scope scope, Tank tank, Pump pump, PostEvent request, String reference, String notes) {
        BigDecimal nextMeter = checkedMeter(pump, request);
        BigDecimal quantity = nextMeter.subtract(pump.meterLitres());
        if (quantity.signum() <= 0 || quantity.compareTo(MAX_ISSUE) > 0) {
            throw invalid("The dispensing meter must increase by more than zero and by at most 1,000,000 litres");
        }
        BigDecimal next = tank.stockLitres().subtract(quantity);
        checkStock(tank, next);
        if (request.vehicleId() == null || request.odometerKm() == null) throw invalid("Select the vehicle and enter its odometer");
        BigDecimal price = tank.averageUnitCost();
        var fill = fuel.create(scope, new FleetFuelService.FillInput(request.vehicleId(), request.tripId(), request.driverId(),
            request.occurredAt(), tank.fuelType(), request.fillLevel() == null ? "UNKNOWN" : request.fillLevel(), quantity,
            price, request.odometerKm(), OWNED_DEPOT, reference, notes));
        return new Posting(next, nextMeter, price, price, fill);
    }

    private static Posting stock(Tank tank, PostEvent request, String notes) {
        if (notes == null || request.observedStock() == null) throw invalid("Enter measured stock and a reconciliation reason");
        if (request.expectedStock() == null || request.expectedStock().compareTo(tank.stockLitres()) != 0) {
            throw conflict("The tank balance has changed. Refresh and verify the measured stock again");
        }
        BigDecimal next = request.observedStock();
        checkStock(tank, next);
        if (next.signum() > 0 && tank.averageUnitCost() == null) throw invalid("Post an opening fuel receipt with its unit cost first");
        return new Posting(next, null, tank.averageUnitCost(), tank.averageUnitCost(), null);
    }

    private static Posting meter(Tank tank, Pump pump, PostEvent request, String notes) {
        if (notes == null) throw invalid("Enter a pump reconciliation reason");
        return new Posting(tank.stockLitres(), checkedMeter(pump, request), null, tank.averageUnitCost(), null);
    }

    private static BigDecimal checkedMeter(Pump pump, PostEvent request) {
        if (request.expectedMeter() == null || request.expectedMeter().compareTo(pump.meterLitres()) != 0) {
            throw conflict("The pump meter has changed. Refresh and verify the readings again");
        }
        if (request.meterReading() == null || request.meterReading().compareTo(pump.meterLitres()) < 0) {
            throw invalid("Enter a meter reading at or above the last reading");
        }
        return request.meterReading();
    }

    private static void checkStock(Tank tank, BigDecimal balance) {
        if (balance.signum() < 0) throw conflict("Not enough fuel remains in this tank");
        if (balance.compareTo(tank.capacityLitres()) > 0) throw conflict("This posting would exceed the tank capacity");
    }

    private static String code(String code) {
        String normalized = code.strip().toUpperCase(Locale.ROOT);
        if (normalized.length() > 40) throw invalid("The fuel asset code cannot be longer than 40 characters");
        return normalized;
    }

    private static String fingerprint(PostEvent event) {
        Object[] fields = {event.eventType(), event.tankId(), event.pumpId(), event.occurredAt(), event.reference().strip(),
            event.receiptLitres(), event.unitPrice(), event.expectedStock(), event.observedStock(), event.expectedMeter(),
            event.meterReading(), event.vehicleId(), event.driverId(), event.tripId(), event.odometerKm(), event.fillLevel(), clean(event.notes())};
        StringBuilder payload = new StringBuilder();
        for (Object field : fields) {
            if (field == null) payload.append("-1:");
            else {
                String value = field instanceof BigDecimal decimal ? decimal.stripTrailingZeros().toPlainString() : field.toString();
                payload.append(value.length()).append(':').append(value);
            }
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(payload.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    record Workspace(List<Tank> tanks, List<Pump> pumps, Page activity, LocalDate businessDate, String timezone, String currency,
                     LocalDate from, LocalDate to) { }
    private record Posting(BigDecimal afterStock, BigDecimal afterMeter, BigDecimal price, BigDecimal average, FleetFuelService.Fill fill) { }

    record NewTank(@NotBlank @Size(max = 40) String code, @NotBlank @Size(max = 180) String name,
                   @Size(max = 180) String location, @NotBlank @Pattern(regexp = FUEL_TYPES) String fuelType,
                   @NotNull @DecimalMin("0.001") @Digits(integer = 9, fraction = 3) BigDecimal capacityLitres) { }
    record TankEdit(@NotNull @Min(0) Long version, @NotBlank @Size(max = 180) String name, @Size(max = 180) String location,
                    @NotNull @DecimalMin("0.001") @Digits(integer = 9, fraction = 3) BigDecimal capacityLitres,
                    @NotNull Boolean active) { }
    record NewPump(@NotNull UUID tankId, @NotBlank @Size(max = 40) String code, @NotBlank @Size(max = 180) String name,
                   @NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 3) BigDecimal meterLitres) { }
    record PumpEdit(@NotNull @Min(0) Long version, @NotBlank @Size(max = 180) String name, @NotNull Boolean active) { }

    record PostEvent(@NotNull UUID requestId, @NotNull Kind eventType, @NotNull UUID tankId, UUID pumpId,
                     @NotNull LocalDateTime occurredAt, @NotBlank @Size(max = 100) String reference,
                     @DecimalMin("0.001") @Digits(integer = 9, fraction = 3) BigDecimal receiptLitres,
                     @DecimalMin("0") @DecimalMax("100000") @Digits(integer = 6, fraction = 4) BigDecimal unitPrice,
                     @DecimalMin("0") @Digits(integer = 9, fraction = 3) BigDecimal expectedStock,
                     @DecimalMin("0") @Digits(integer = 9, fraction = 3) BigDecimal observedStock,
                     @DecimalMin("0") @Digits(integer = 12, fraction = 3) BigDecimal expectedMeter,
                     @DecimalMin("0") @Digits(integer = 12, fraction = 3) BigDecimal meterReading,
                     UUID vehicleId, UUID driverId, UUID tripId, @Min(0) @Max(100000000) Long odometerKm,
                     @Pattern(regexp = "FULL|PARTIAL|UNKNOWN") String fillLevel, @Size(max = 2000) String notes) { }
}
