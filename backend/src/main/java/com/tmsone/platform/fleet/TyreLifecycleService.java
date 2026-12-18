package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.TyreInputs.*;
import static com.tmsone.platform.fleet.TyreReadStore.date;
import static com.tmsone.platform.fleet.TyreReadStore.id;
import static com.tmsone.platform.fleet.TyreReadStore.unknown;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TyreLifecycleService {
    private static final String ACTIVE_FITMENT = """
        SELECT id,tyre_id,vehicle_id,position,mounted_on,observed_odometer_km,removed_on
        FROM fleet_tyre_fitments WHERE tenant_id=? AND branch_id=? AND removed_on IS NULL
        """;

    private final JdbcTemplate jdbc;
    private final TyreReadStore read;
    private final FleetCostLedger ledger;

    public TyreLifecycleService(JdbcTemplate jdbc, TyreReadStore read, FleetCostLedger ledger) {
        this.jdbc = jdbc;
        this.read = read;
        this.ledger = ledger;
    }

    TyreReadStore.Workspace workspace(TyreScope scope) { return read.workspace(scope); }
    TyreReadStore.Detail detail(TyreScope scope, UUID tyreId) { return read.detail(scope, tyreId); }

    @Transactional
    public TyreReadStore.Detail register(TyreScope scope, Register input) {
        lockBranch(scope);
        verifyDate(scope, input.purchasedOn());
        return detail(scope, persistRegistration(scope, input));
    }

    @Transactional
    public TyreReadStore.Detail updateMaster(TyreScope scope, UUID tyreId, UpdateMaster input) {
        lockBranch(scope);
        Header current = header(scope, tyreId);
        if (!input.purchasedOn().equals(current.purchasedOn())) {
            verifyPurchaseDate(scope, tyreId, input.purchasedOn());
        }
        jdbc.update("""
            UPDATE fleet_tyres SET brand_model=?, tyre_size=?, supplier=?, purchased_on=?, purchase_cost=?
            WHERE tenant_id=? AND branch_id=? AND id=?
            """, input.brandModel().strip(), input.tyreSize().strip(), optional(input.supplier()),
            input.purchasedOn(), input.purchaseCost(), scope.tenantId(), scope.branchId(), tyreId);
        return detail(scope, tyreId);
    }

    UUID persistRegistration(TyreScope scope, Register input) {
        UUID tyreId;
        try {
            tyreId = jdbc.queryForObject("""
                INSERT INTO fleet_tyres(tenant_id,branch_id,serial,brand_model,tyre_size,purchased_on,purchase_cost,
                                        initial_tread_mm,last_tread_mm,supplier,store_location)
                VALUES (?,?,?,?,?,?,?,?,?,?,?) RETURNING id
                """, UUID.class, scope.tenantId(),scope.branchId(),registrationSerial(input.serial()),input.brandModel().strip(),input.tyreSize().strip(),
                input.purchasedOn(),input.purchaseCost(),input.initialTreadMm(),input.initialTreadMm(),
                optional(input.supplier()),input.storeLocation().strip());
        } catch (DuplicateKeyException failure) {
            throw conflict("This tyre serial is already registered in the tenant");
        }
        history(scope,tyreId,"REGISTERED",input.purchasedOn(),null,null,null,input.notes());
        return tyreId;
    }

    static String registrationSerial(String serial) { return serial.strip().toUpperCase(Locale.ROOT); }

    @Transactional
    public TyreReadStore.Detail inspect(TyreScope scope, UUID tyreId, Inspect input) {
        lockBranch(scope);
        Header tyre = header(scope,tyreId);
        requireHandling(tyre);
        chronological(scope,tyre,input.inspectedOn());
        Fitment current = active(scope,tyreId);
        confirmFitment(current,input.fitmentId());
        LocalDate next = input.nextInspectionOn() == null ? input.inspectedOn().plusDays(30) : input.nextInspectionOn();
        if (next.isBefore(input.inspectedOn())) throw invalid("Next inspection cannot be before the recorded inspection");
        if (input.observedOdometerKm() != null) {
            if (current == null) throw invalid("A stored tyre has no vehicle odometer reading");
            minOdometer(read.vehicle(scope,current.vehicleId()),input.observedOdometerKm());
            jdbc.update("""
                UPDATE fleet_tyre_fitments SET observed_odometer_km=? WHERE tenant_id=? AND branch_id=? AND id=?
                """, input.observedOdometerKm(),scope.tenantId(),scope.branchId(),current.id());
        }
        jdbc.update("""
            INSERT INTO fleet_tyre_inspections(tenant_id,branch_id,tyre_id,fitment_id,inspected_on,tread_mm,pressure_psi,
                condition,inspector,observed_odometer_km,next_inspection_on,notes) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
            """, scope.tenantId(),scope.branchId(),tyreId,current == null ? null : current.id(),input.inspectedOn(),
            input.treadMm(),input.pressurePsi(),input.condition(),input.inspector().strip(),input.observedOdometerKm(),next,optional(input.notes()));
        jdbc.update("""
            UPDATE fleet_tyres SET last_tread_mm=?,last_condition=? WHERE tenant_id=? AND branch_id=? AND id=?
            """, input.treadMm(),input.condition(),scope.tenantId(),scope.branchId(),tyreId);
        historyForFitment(scope,tyreId,"INSPECTED",input.inspectedOn(),current,input.condition(),input.notes());
        return detail(scope,tyreId);
    }

    @Transactional
    public TyreReadStore.Detail move(TyreScope scope, UUID tyreId, Move input) {
        lockBranch(scope);
        Header tyre = header(scope,tyreId);
        requireFitReady(tyre);
        chronological(scope,tyre,input.movedOn());
        Fitment current = active(scope,tyreId);
        confirmFitment(current,input.fitmentId());
        TyreReadStore.Vehicle destination = availableForWork(scope,input.vehicleId());
        if (!destination.positions().contains(input.position())) {
            throw invalid("Choose a tyre position available on this vehicle or trailer");
        }
        minOdometer(destination,input.toOdometerKm());
        if (current != null && current.vehicleId().equals(destination.id()) && current.position().equals(input.position())) {
            throw invalid("Select a different wheel position or vehicle");
        }
        Fitment occupant = jdbc.query(ACTIVE_FITMENT + " AND vehicle_id=? AND position=?",
            rs -> rs.next() ? fitment(rs) : null,scope.tenantId(),scope.branchId(),destination.id(),input.position());
        if (input.swapWithFitmentId() != null && (occupant == null || !input.swapWithFitmentId().equals(occupant.id()))) {
            throw conflict("The destination wheel assignment has changed. Refresh the record before continuing");
        }
        if (occupant != null && (!input.swap() || current == null)) {
            throw conflict("The destination wheel already has a tyre. Select an empty position or swap two fitted tyres");
        }
        long fromOdo = 0;
        if (current != null) {
            TyreReadStore.Vehicle source = current.vehicleId().equals(destination.id()) ? destination : availableForWork(scope,current.vehicleId());
            fromOdo = input.fromOdometerKm() == null && source.id().equals(destination.id())
                ? input.toOdometerKm() : minimumReading(input.fromOdometerKm());
            if (source.id().equals(destination.id()) && fromOdo != input.toOdometerKm()) {
                throw invalid("Rotation on one vehicle must use the same odometer reading at both positions");
            }
            minOdometer(source,fromOdo);
        } else if (input.fromOdometerKm() != null) {
            throw invalid("A stored tyre has no source vehicle odometer");
        }
        if (occupant != null) {
            Header other = header(scope,occupant.tyreId());
            requireFitReady(other);
            chronological(scope,other,input.movedOn());
            close(scope,occupant,input.movedOn(),input.toOdometerKm());
            close(scope,current,input.movedOn(),fromOdo);
            mount(scope,other,current.vehicleId(),current.position(),input.movedOn(),fromOdo);
            history(scope,other.id(),"SWAPPED",input.movedOn(),current.vehicleId(),current.position(),input.reason(),input.notes());
        } else if (current != null) {
            close(scope,current,input.movedOn(),fromOdo);
        }
        mount(scope,tyre,destination.id(),input.position(),input.movedOn(),input.toOdometerKm());
        String action = occupant != null ? "SWAPPED" : current == null ? "FITTED"
            : current.vehicleId().equals(destination.id()) ? "ROTATED" : "TRANSFERRED";
        history(scope,tyreId,action,input.movedOn(),destination.id(),input.position(),input.reason(),input.notes());
        return detail(scope,tyreId);
    }

    @Transactional
    public TyreReadStore.Detail remove(TyreScope scope, UUID tyreId, Remove input) {
        lockBranch(scope);
        Header tyre = header(scope,tyreId);
        Fitment current = active(scope,tyreId);
        if (current == null) throw conflict("The tyre is not fitted on a vehicle");
        confirmFitment(current,input.fitmentId());
        chronological(scope,tyre,input.removedOn());
        minOdometer(availableForWork(scope,current.vehicleId()),input.odometerKm());
        close(scope,current,input.removedOn(),input.odometerKm());
        jdbc.update("""
            UPDATE fleet_tyres SET status='IN_STOCK',store_location=? WHERE tenant_id=? AND branch_id=? AND id=?
            """, input.storeLocation().strip(),scope.tenantId(),scope.branchId(),tyreId);
        historyForFitment(scope,tyreId,"REMOVED",input.removedOn(),current,input.reason(),input.notes());
        return detail(scope,tyreId);
    }

    @Transactional
    public TyreReadStore.Detail sendForRetread(TyreScope scope, UUID tyreId, SendRetread input) {
        lockBranch(scope);
        Header tyre = header(scope,tyreId);
        requireHandling(tyre);
        chronological(scope,tyre,input.sentOn());
        if (input.expectedOn().isBefore(input.sentOn())) throw invalid("Expected return cannot be before the sending date");
        Fitment current = active(scope,tyreId);
        confirmFitment(current,input.fitmentId());
        if (current != null) {
            long odometer = minimumReading(input.removedOdometerKm());
            minOdometer(availableForWork(scope,current.vehicleId()),odometer);
            close(scope,current,input.sentOn(),odometer);
        } else if (input.removedOdometerKm() != null) {
            throw invalid("A stored tyre has no removal odometer");
        }
        Fitment attributable = current == null ? lastFitment(scope,tyreId) : current;
        jdbc.update("""
            INSERT INTO fleet_tyre_retreads(tenant_id,branch_id,tyre_id,attributed_vehicle_id,removed_fitment_id,
                sent_on,expected_on,supplier,pattern,tread_mm,quoted_cost,notes) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
            """, scope.tenantId(),scope.branchId(),tyreId,attributable == null ? null : attributable.vehicleId(),
            current == null ? null : current.id(),input.sentOn(),input.expectedOn(),input.supplier().strip(),input.pattern().strip(),
            input.treadMm(),input.quotedCost(),optional(input.notes()));
        jdbc.update("""
            UPDATE fleet_tyres SET status='RETREAD',last_tread_mm=? WHERE tenant_id=? AND branch_id=? AND id=?
            """, input.treadMm(),scope.tenantId(),scope.branchId(),tyreId);
        historyForFitment(scope,tyreId,"RETREAD_SENT",input.sentOn(),current,input.supplier(),input.notes());
        return detail(scope,tyreId);
    }

    @Transactional
    public TyreReadStore.Detail receiveRetread(TyreScope scope, UUID tyreId, UUID retreadId, ReceiveRetread input) {
        lockBranch(scope);
        Header tyre = header(scope,tyreId);
        if (!"RETREAD".equals(tyre.status())) throw conflict("The tyre has no open retread request");
        chronological(scope,tyre,input.returnedOn());
        OpenRetread retread = jdbc.query("""
            SELECT attributed_vehicle_id,sent_on FROM fleet_tyre_retreads
            WHERE tenant_id=? AND branch_id=? AND tyre_id=? AND id=? AND returned_on IS NULL
            """, rs -> rs.next() ? new OpenRetread(id(rs,"attributed_vehicle_id"),date(rs,"sent_on")) : null,
            scope.tenantId(),scope.branchId(),tyreId,retreadId);
        if (retread == null) throw unknown("Open retread record not found for this tyre");
        if (input.returnedOn().isBefore(retread.sentOn())) throw invalid("Return date cannot be before the tyre was sent");
        jdbc.update("""
            UPDATE fleet_tyre_retreads SET returned_on=?,actual_cost=?,returned_tread_mm=?,receipt_reference=?
            WHERE tenant_id=? AND branch_id=? AND tyre_id=? AND id=?
            """, input.returnedOn(),input.actualCost(),input.returnedTreadMm(),optional(input.receiptReference()),
            scope.tenantId(),scope.branchId(),tyreId,retreadId);
        jdbc.update("""
            UPDATE fleet_tyres SET status='IN_STOCK',store_location=?,last_tread_mm=?,last_condition=NULL
            WHERE tenant_id=? AND branch_id=? AND id=?
            """, input.storeLocation().strip(),input.returnedTreadMm(),scope.tenantId(),scope.branchId(),tyreId);
        if (retread.vehicleId() != null) {
            recordCost(scope,retread.vehicleId(),input.returnedOn(),input.actualCost(),"TYRE_RETREAD",retreadId,tyre.serial());
        }
        history(scope,tyreId,"RETREAD_RECEIVED",input.returnedOn(),retread.vehicleId(),null,input.receiptReference(),input.notes());
        return detail(scope,tyreId);
    }

    @Transactional
    public TyreReadStore.Detail dispose(TyreScope scope, UUID tyreId, Dispose input) {
        lockBranch(scope);
        Header tyre = header(scope,tyreId);
        requireHandling(tyre);
        Fitment current = active(scope,tyreId);
        confirmFitment(current,input.fitmentId());
        if ("FITTED".equals(tyre.status()) != (current != null)) {
            throw conflict("The tyre's wheel assignment is unavailable. Refresh the record before continuing");
        }
        chronological(scope,tyre,input.disposedOn());
        if (current != null) {
            long odometer = minimumReading(input.removedOdometerKm());
            minOdometer(availableForWork(scope,current.vehicleId()),odometer);
            close(scope,current,input.disposedOn(),odometer);
        } else if (input.removedOdometerKm() != null) {
            throw invalid("A stored tyre has no removal odometer");
        }
        jdbc.update("UPDATE fleet_tyres SET status='DISPOSED' WHERE tenant_id=? AND branch_id=? AND id=?",
            scope.tenantId(),scope.branchId(),tyreId);
        historyForFitment(scope,tyreId,"DISPOSED",input.disposedOn(),current,input.reason(),input.notes());
        return detail(scope,tyreId);
    }

    private void mount(TyreScope scope, Header tyre, UUID vehicleId, String position, LocalDate day, long odometer) {
        Boolean previous = jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM fleet_tyre_fitments WHERE tenant_id=? AND branch_id=? AND tyre_id=?)
            """, Boolean.class,scope.tenantId(),scope.branchId(),tyre.id());
        jdbc.update("""
            INSERT INTO fleet_tyre_fitments(tenant_id,branch_id,tyre_id,vehicle_id,position,mounted_on,mounted_odometer_km,observed_odometer_km)
            VALUES (?,?,?,?,?,?,?,?)
            """, scope.tenantId(),scope.branchId(),tyre.id(),vehicleId,position,day,odometer,odometer);
        jdbc.update("UPDATE fleet_tyres SET status='FITTED' WHERE tenant_id=? AND branch_id=? AND id=?",scope.tenantId(),scope.branchId(),tyre.id());
        if (Boolean.FALSE.equals(previous) && tyre.purchaseCost() != null) {
            recordCost(scope,vehicleId,day,tyre.purchaseCost(),"TYRE_PURCHASE",tyre.id(),tyre.serial());
        }
        var unallocated = jdbc.query("""
            UPDATE fleet_tyre_retreads SET attributed_vehicle_id=?
            WHERE tenant_id=? AND branch_id=? AND tyre_id=? AND attributed_vehicle_id IS NULL AND returned_on IS NOT NULL
            RETURNING id,returned_on,actual_cost
            """, (rs, row) -> new ActualCost(id(rs,"id"),date(rs,"returned_on"),rs.getBigDecimal("actual_cost")),
            vehicleId,scope.tenantId(),scope.branchId(),tyre.id());
        for (ActualCost spent : unallocated) {
            recordCost(scope,vehicleId,spent.day(),spent.amount(),"TYRE_RETREAD",spent.id(),tyre.serial());
        }
    }

    private void close(TyreScope scope, Fitment current, LocalDate day, long odometer) {
        if (day.isBefore(current.mountedOn()) || odometer < current.observedOdometerKm()) {
            throw invalid("Removal date and odometer cannot precede the existing fitment readings");
        }
        jdbc.update("""
            UPDATE fleet_tyre_fitments SET removed_on=?,removed_odometer_km=?
            WHERE tenant_id=? AND branch_id=? AND id=? AND removed_on IS NULL
            """, day,odometer,scope.tenantId(),scope.branchId(),current.id());
    }

    private void recordCost(TyreScope scope, UUID vehicleId, LocalDate day, BigDecimal amount, String sourceType, UUID sourceId, String serial) {
        ledger.record(scope.tenantId(),scope.branchId(),vehicleId,"TYRES",day,amount,sourceType,sourceId,serial);
    }

    void lockBranch(TyreScope scope) {
        jdbc.queryForObject("SELECT id FROM branches WHERE tenant_id=? AND id=? FOR UPDATE",UUID.class,scope.tenantId(),scope.branchId());
    }

    private Header header(TyreScope scope, UUID tyreId) {
        Header header = jdbc.query("""
            SELECT id,serial,status,last_condition,purchased_on,purchase_cost FROM fleet_tyres WHERE tenant_id=? AND branch_id=? AND id=?
            """, rs -> rs.next() ? new Header(id(rs,"id"),rs.getString("serial"),rs.getString("status"),rs.getString("last_condition"),
                date(rs,"purchased_on"),rs.getBigDecimal("purchase_cost")) : null, scope.tenantId(),scope.branchId(),tyreId);
        if (header == null) throw unknown("Tyre not found in this branch");
        return header;
    }

    private Fitment active(TyreScope scope, UUID tyreId) {
        return jdbc.query(ACTIVE_FITMENT + " AND tyre_id=?",rs -> rs.next() ? fitment(rs) : null,scope.tenantId(),scope.branchId(),tyreId);
    }

    private Fitment lastFitment(TyreScope scope, UUID tyreId) {
        return jdbc.query("""
            SELECT id,tyre_id,vehicle_id,position,mounted_on,observed_odometer_km,removed_on
            FROM fleet_tyre_fitments WHERE tenant_id=? AND branch_id=? AND tyre_id=?
            ORDER BY removed_on DESC NULLS FIRST,mounted_on DESC,id DESC LIMIT 1
            """, rs -> rs.next() ? fitment(rs) : null,scope.tenantId(),scope.branchId(),tyreId);
    }

    private static Fitment fitment(ResultSet rs) throws SQLException {
        return new Fitment(id(rs,"id"),id(rs,"tyre_id"),id(rs,"vehicle_id"),rs.getString("position"),
            date(rs,"mounted_on"),rs.getLong("observed_odometer_km"));
    }

    private void chronological(TyreScope scope, Header tyre, LocalDate when) {
        verifyDate(scope,when);
        LocalDate last = jdbc.queryForObject("""
            SELECT greatest(
                (SELECT max(event_on) FROM fleet_tyre_events e
                 WHERE (e.tenant_id,e.branch_id,e.tyre_id)=(t.tenant_id,t.branch_id,t.id) AND e.action<>'REGISTERED'),
                (SELECT max(inspected_on) FROM fleet_tyre_inspections i WHERE i.tenant_id=t.tenant_id AND i.branch_id=t.branch_id AND i.tyre_id=t.id),
                (SELECT max(COALESCE(removed_on,mounted_on)) FROM fleet_tyre_fitments f WHERE f.tenant_id=t.tenant_id AND f.branch_id=t.branch_id AND f.tyre_id=t.id),
                t.purchased_on
            ) FROM fleet_tyres t WHERE t.tenant_id=? AND t.branch_id=? AND t.id=?
            """, LocalDate.class,scope.tenantId(),scope.branchId(),tyre.id());
        if (when.isBefore(last == null ? tyre.purchasedOn() : last)) throw invalid("The date cannot precede the tyre's latest recorded activity");
    }

    private void verifyDate(TyreScope scope, LocalDate when) {
        if (when.isAfter(read.branch(scope).asOf())) throw invalid("Completed tyre activity cannot be dated in the future");
    }

    private void verifyPurchaseDate(TyreScope scope, UUID tyreId, LocalDate purchasedOn) {
        if (purchasedOn.isAfter(read.branch(scope).asOf())) {
            throw purchaseDateProblem("TYRE_PURCHASE_DATE_IN_FUTURE", "Purchase date cannot be in the future");
        }
        LocalDate firstActivity = jdbc.queryForObject("""
            SELECT least(
                (SELECT min(event_on) FROM fleet_tyre_events e
                 WHERE (e.tenant_id,e.branch_id,e.tyre_id)=(t.tenant_id,t.branch_id,t.id) AND e.action<>'REGISTERED'),
                (SELECT min(mounted_on) FROM fleet_tyre_fitments f
                 WHERE (f.tenant_id,f.branch_id,f.tyre_id)=(t.tenant_id,t.branch_id,t.id)),
                (SELECT min(inspected_on) FROM fleet_tyre_inspections i
                 WHERE (i.tenant_id,i.branch_id,i.tyre_id)=(t.tenant_id,t.branch_id,t.id)),
                (SELECT min(sent_on) FROM fleet_tyre_retreads r
                 WHERE (r.tenant_id,r.branch_id,r.tyre_id)=(t.tenant_id,t.branch_id,t.id))
            ) FROM fleet_tyres t WHERE t.tenant_id=? AND t.branch_id=? AND t.id=?
            """, LocalDate.class, scope.tenantId(), scope.branchId(), tyreId);
        if (firstActivity != null && purchasedOn.isAfter(firstActivity)) {
            throw purchaseDateProblem("TYRE_PURCHASE_DATE_AFTER_LIFECYCLE",
                "Purchase date cannot be after the tyre's first recorded lifecycle activity");
        }
    }

    private static ResponseStatusException purchaseDateProblem(String code, String message) {
        var problem = invalid(message);
        problem.getBody().setProperty("code", code);
        return problem;
    }

    private TyreReadStore.Vehicle availableForWork(TyreScope scope, UUID vehicleId) {
        TyreReadStore.Vehicle vehicle = read.vehicle(scope,vehicleId);
        if (vehicle.onTrip()) throw conflict("Wheel positions cannot be changed while the vehicle or trailer is assigned to an active trip");
        return vehicle;
    }

    private static void minOdometer(TyreReadStore.Vehicle vehicle, long odometer) {
        if (odometer < vehicle.odometerKm()) throw invalid("Odometer cannot be lower than the latest reading for " + vehicle.code());
    }

    private static long minimumReading(Long odometer) {
        if (odometer == null) throw invalid("Enter the odometer reading for the source vehicle");
        return odometer;
    }

    private static void confirmFitment(Fitment current, UUID expected) {
        if (!Objects.equals(expected, current == null ? null : current.id())) {
            throw conflict("The tyre's wheel assignment has changed. Refresh the record before continuing");
        }
    }

    private static void requireHandling(Header tyre) {
        if (!"IN_STOCK".equals(tyre.status()) && !"FITTED".equals(tyre.status())) throw conflict("This tyre is unavailable for the requested action");
    }

    private static void requireFitReady(Header tyre) {
        requireHandling(tyre);
        if ("REPAIR".equals(tyre.condition()) || "REMOVE_FROM_SERVICE".equals(tyre.condition())) {
            throw conflict("The tyre needs repair and a satisfactory inspection before it can be fitted");
        }
    }

    private void historyForFitment(TyreScope scope, UUID tyreId, String action, LocalDate day, Fitment fitment, String reason, String notes) {
        history(scope,tyreId,action,day,fitment == null ? null : fitment.vehicleId(),fitment == null ? null : fitment.position(),reason,notes);
    }

    private void history(TyreScope scope, UUID tyreId, String action, LocalDate day, UUID vehicleId, String position, String reason, String notes) {
        UUID event = jdbc.queryForObject("""
            INSERT INTO fleet_tyre_events(tenant_id,branch_id,tyre_id,vehicle_id,position,action,event_on,reason,notes,actor_id)
            VALUES (?,?,?,?,?,?,?,?,?,?) RETURNING id
            """, UUID.class,scope.tenantId(),scope.branchId(),tyreId,vehicleId,position,action,day,optional(reason),optional(notes),scope.userId());
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (?,?,?,'tyre',?,jsonb_build_object('branchId',cast(? AS text),'eventId',cast(? AS text),'vehicleId',cast(? AS text)))
            """, scope.tenantId(),scope.userId(),"fleet.tyre."+action.toLowerCase(Locale.ROOT),tyreId.toString(),scope.branchId(),event,vehicleId);
    }

    private static String optional(String text) { return text == null || text.isBlank() ? null : text.strip(); }
    private static ResponseStatusException invalid(String detail) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,detail); }
    private static ResponseStatusException conflict(String detail) { return new ResponseStatusException(HttpStatus.CONFLICT,detail); }

    private record Header(UUID id, String serial, String status, String condition, LocalDate purchasedOn, BigDecimal purchaseCost) { }
    private record Fitment(UUID id, UUID tyreId, UUID vehicleId, String position, LocalDate mountedOn, long observedOdometerKm) { }
    private record OpenRetread(UUID vehicleId, LocalDate sentOn) { }
    private record ActualCost(UUID id, LocalDate day, BigDecimal amount) { }
}
