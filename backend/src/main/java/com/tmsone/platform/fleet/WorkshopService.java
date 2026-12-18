package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.WorkshopPartsInputs.*;
import static com.tmsone.platform.fleet.WorkshopPartsStore.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class WorkshopService {
    private static final String SCHEDULE_SELECT = """
        SELECT s.*, v.code AS vehicle_code, v.name AS vehicle_name,
            j.code AS job_code, v.odometer_km AS current_odometer_km,
            s.due_date - CAST(now() AT TIME ZONE b.timezone AS date) AS days_remaining,
            CASE WHEN v.odometer_km IS NOT NULL THEN s.due_odometer_km - v.odometer_km END AS km_remaining,
            (COALESCE(s.due_date <= CAST(now() AT TIME ZONE b.timezone AS date),false)
                OR COALESCE(v.odometer_km >= s.due_odometer_km,false)) AS due_now
        FROM fleet_service_schedules s
        JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id) = (s.tenant_id,s.branch_id,s.vehicle_id)
        JOIN branches b ON (b.tenant_id,b.id) = (s.tenant_id,s.branch_id)
        LEFT JOIN fleet_work_orders j ON (j.tenant_id,j.branch_id,j.id) = (s.tenant_id,s.branch_id,s.work_order_id)
        WHERE s.tenant_id=:tenant AND s.branch_id=:branch
        """;

    private final WorkshopPartsStore store;
    private final SparePartsService parts;
    private final FleetCostLedger costs;

    WorkshopService(WorkshopPartsStore store, SparePartsService parts, FleetCostLedger costs) {
        this.store = store;
        this.parts = parts;
        this.costs = costs;
    }

    Map<String, Object> dashboard(WorkshopScope scope) {
        return Map.of("currency", store.currency(scope), "businessDate", store.today(scope),
            "vehicles", store.assets(scope, false), "drivers", store.assets(scope, true), "activeTrips", store.activeTrips(scope),
            "jobs", store.list(scope, JOB_SELECT + " ORDER BY j.opened_at DESC,j.code DESC"),
            "schedules", store.list(scope, SCHEDULE_SELECT + " ORDER BY s.due_date NULLS LAST,s.created_at DESC"));
    }

    Map<String, Object> detail(WorkshopScope scope, UUID jobId) {
        return store.jobDetail(scope, jobId);
    }

    Map<String, Object> detail(WorkshopScope scope, UUID jobId, boolean includeMovements) {
        return store.jobDetail(scope, jobId, includeMovements);
    }

    @Transactional
    public Map<String, Object> createJob(WorkshopScope scope, JobInput request) {
        store.lockBranch(scope);
        var vehicle = store.asset(scope, request.vehicleId(), "VEHICLE");
        LocalDateTime at = store.now(scope);
        UUID jobId = store.insert(scope, """
            INSERT INTO fleet_work_orders(tenant_id,branch_id,vehicle_id,category,description,priority,odometer_km,
                reported_by,workshop,mechanic,bay,target_date,estimated_labour,estimated_parts,blocks_dispatch,
                opened_at,offroad_at,notes)
            VALUES(:tenant,:branch,:vehicle,:category,:description,:priority,:odometer,:reporter,:workshop,:mechanic,
                :bay,:due,:labour,:parts,:blocking,:at,:offroadAt,:notes) RETURNING id
            """, "vehicle", request.vehicleId(), "category", request.category(), "description", clean(request.description()),
            "priority", request.priority(), "odometer", request.odometerKm() == null ? vehicle.get("odometerKm") : request.odometerKm(),
            "reporter", clean(request.reportedBy()), "workshop", clean(request.workshop()), "mechanic", clean(request.mechanic()),
            "bay", request.bay(), "due", request.targetDate(), "labour", zero(request.estimatedLabour()),
            "parts", zero(request.estimatedParts()), "blocking", request.blocksDispatch(), "at", at,
            "offroadAt", request.blocksDispatch() ? at : null, "notes", clean(request.notes()));
        record(scope, jobId, at, "CREATED", request.notes());
        return detail(scope, jobId);
    }

    @Transactional
    public Map<String, Object> editJob(WorkshopScope scope, UUID jobId, JobInput request) {
        store.lockBranch(scope);
        var job = store.openJob(scope, jobId);
        if (!"OPEN".equals(text(job, "status")) || job.get("breakdownAt") != null) {
            throw conflict("Only open job cards without a breakdown report can be edited");
        }
        if (!request.vehicleId().equals(id(job, "vehicleId"))) {
            throw invalid("A job card retains its original vehicle");
        }
        boolean blocks = Boolean.TRUE.equals(job.get("blocksDispatch")) || request.blocksDispatch();
        LocalDateTime at = store.now(scope);
        store.update(scope, """
            UPDATE fleet_work_orders SET category=:category,description=:description,priority=:priority,
                odometer_km=:odometer,reported_by=:reporter,workshop=:workshop,mechanic=:mechanic,bay=:bay,
                target_date=:due,estimated_labour=:labour,estimated_parts=:parts,blocks_dispatch=:blocks,
                offroad_at=CASE WHEN :blocks THEN COALESCE(offroad_at,:at) ELSE NULL END,notes=:notes
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "id", jobId, "category", request.category(), "description", clean(request.description()),
            "priority", request.priority(), "odometer", request.odometerKm(), "reporter", clean(request.reportedBy()),
            "workshop", clean(request.workshop()), "mechanic", clean(request.mechanic()), "bay", request.bay(),
            "due", request.targetDate(), "labour", zero(request.estimatedLabour()), "parts", zero(request.estimatedParts()),
            "blocks", blocks, "at", at, "notes", clean(request.notes()));
        record(scope, jobId, at, "UPDATED", request.notes());
        return detail(scope, jobId);
    }

    @Transactional
    public Map<String, Object> reportBreakdown(WorkshopScope scope, BreakdownInput request) {
        store.lockBranch(scope);
        var vehicle = store.asset(scope, request.vehicleId(), "VEHICLE");
        if (request.driverId() != null) store.asset(scope, request.driverId(), "DRIVER");
        UUID tripId = affectedTrip(scope, request.vehicleId(), request.tripId(), request.driverId());
        LocalDateTime at = store.now(scope);
        if (request.breakdownAt().isAfter(at.plusMinutes(5))) {
            throw invalid("A breakdown time cannot be in the future");
        }
        boolean severe = Set.of("IMMOBILIZED","SAFETY_CRITICAL").contains(request.severity());
        boolean blocksDispatch = severe || request.blocksDispatch();
        String priority = severe ? "URGENT" : "MAJOR".equals(request.severity()) ? "HIGH" : "NORMAL";
        UUID jobId = store.insert(scope, """
            INSERT INTO fleet_work_orders(tenant_id,branch_id,vehicle_id,category,description,priority,odometer_km,
                blocks_dispatch,opened_at,offroad_at,notes,breakdown_at,breakdown_location,severity,driver_id,driver_contact,
                recovery_required,replacement_needed,trip_id)
            VALUES(:tenant,:branch,:vehicle,'BREAKDOWN',:description,:priority,:odometer,:blocking,:at,:offroad,:notes,
                :reportedAt,:location,:severity,:driver,:contact,:recovery,:replacement,:trip) RETURNING id
            """, "vehicle", request.vehicleId(), "description", clean(request.description()), "priority", priority,
            "odometer", vehicle.get("odometerKm"), "blocking", blocksDispatch, "at", at,
            "offroad", blocksDispatch ? request.breakdownAt() : null, "notes", clean(request.notes()),
            "reportedAt", request.breakdownAt(), "location", clean(request.location()), "severity", request.severity(),
            "driver", request.driverId(), "contact", clean(request.driverContact()), "recovery", request.recoveryRequired(),
            "replacement", request.replacementNeeded(), "trip", tripId);
        record(scope, jobId, at, "BREAKDOWN_REPORTED", request.description());
        return detail(scope, jobId);
    }

    @Transactional
    public Map<String, Object> actOnJob(WorkshopScope scope, UUID jobId, JobAction request) {
        store.lockBranch(scope);
        Map<String, Object> job = store.openJob(scope, jobId);
        String status = text(job, "status");
        LocalDateTime at = store.now(scope);
        switch (request.action()) {
            case "START" -> start(scope, job, request, at);
            case "WAIT_FOR_PARTS" -> {
                requireStatus(status, "IN_PROGRESS", "Start the work before marking it as waiting for parts");
                setStatus(scope, jobId, "WAITING_PARTS");
            }
            case "RESUME" -> {
                requireStatus(status, "WAITING_PARTS", "Only jobs waiting for parts can be resumed");
                setStatus(scope, jobId, "IN_PROGRESS");
            }
            case "COMPLETE" -> complete(scope, job, request, at);
            case "CANCEL" -> cancel(scope, jobId, request.note(), at);
            case "UPDATE_RECOVERY" -> updateRecovery(scope, job, request);
            case "NOTE" -> {
                if (clean(request.note()) == null) throw invalid("Enter a job note");
            }
            default -> throw invalid("Unknown job action");
        }
        record(scope, jobId, at, request.action(), request.note());
        return detail(scope, jobId);
    }

    @Transactional
    public Map<String, Object> scheduleService(WorkshopScope scope, ServiceInput request) {
        store.lockBranch(scope);
        store.asset(scope, request.vehicleId(), "VEHICLE");
        if (request.dueDate() == null && request.dueOdometerKm() == null) {
            throw invalid("Provide a due date or a due odometer reading");
        }
        if (request.bay() != null && request.dueDate() == null) {
            throw invalid("Provide a due date to reserve a workspace bay");
        }
        if (request.bay() != null && !store.list(scope, """
            SELECT id FROM fleet_service_schedules WHERE tenant_id=:tenant AND branch_id=:branch AND status='SCHEDULED'
                AND due_date=:date AND bay=:bay AND lower(coalesce(workshop,''))=lower(coalesce(cast(:workshop as text),''))
            LIMIT 1
            """, "date", request.dueDate(), "bay", request.bay(), "workshop", clean(request.workshop())).isEmpty()) {
            throw conflict("That workshop bay is already reserved for this date");
        }
        UUID scheduleId = store.insert(scope, """
            INSERT INTO fleet_service_schedules(tenant_id,branch_id,vehicle_id,package,due_date,due_odometer_km,workshop,bay,notes)
            VALUES(:tenant,:branch,:vehicle,:package,:date,:odometer,:workshop,:bay,:notes) RETURNING id
            """, "vehicle", request.vehicleId(), "package", request.servicePackage(), "date", request.dueDate(),
            "odometer", request.dueOdometerKm(), "workshop", clean(request.workshop()), "bay", request.bay(), "notes", clean(request.notes()));
        store.audit(scope, "fleet.service.scheduled", "fleet_service_schedule", scheduleId);
        return schedule(scope, scheduleId);
    }

    @Transactional
    public Map<String, Object> actOnSchedule(WorkshopScope scope, UUID scheduleId, ScheduleAction request) {
        store.lockBranch(scope);
        var schedule = schedule(scope, scheduleId);
        requireStatus(text(schedule, "status"), "SCHEDULED", "Only a scheduled service can be converted or cancelled");
        UUID jobId = null;
        String action = request.action();
        if ("CONVERT".equals(action)) {
            LocalDateTime at = store.now(scope);
            jobId = store.insert(scope, """
                INSERT INTO fleet_work_orders(tenant_id,branch_id,vehicle_id,category,description,priority,odometer_km,
                    workshop,bay,target_date,opened_at,notes)
                VALUES(:tenant,:branch,:vehicle,'PREVENTIVE',:description,'ROUTINE',:odometer,:workshop,:bay,:due,:at,:notes)
                RETURNING id
                """, "vehicle", id(schedule, "vehicleId"), "description", serviceDescription(text(schedule, "package")),
                "odometer", schedule.get("currentOdometerKm"), "workshop", schedule.get("workshop"),
                "bay", schedule.get("bay"), "due", schedule.get("dueDate"), "at", at, "notes", schedule.get("notes"));
            record(scope, jobId, at, "CREATED", "Converted from " + text(schedule, "code"));
        }
        store.update(scope, """
            UPDATE fleet_service_schedules SET status=:status,work_order_id=:job,
                notes=CASE WHEN cast(:note as text) IS NULL THEN notes ELSE left(concat_ws(chr(10),notes,cast(:note as text)),2000) END
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "status", jobId == null ? "CANCELLED" : "CONVERTED", "job", jobId, "id", scheduleId, "note", clean(request.note()));
        store.audit(scope, "fleet.service." + (jobId == null ? "cancelled" : "converted"), "fleet_service_schedule", scheduleId);
        return schedule(scope, scheduleId);
    }

    private void start(WorkshopScope scope, Map<String, Object> job, JobAction request, LocalDateTime at) {
        requireStatus(text(job, "status"), "OPEN", "Only an open job can be started");
        if (job.get("breakdownAt") == null && store.assetOnTrip(scope, id(job, "vehicleId"))) {
            throw conflict("The vehicle is currently on an active trip");
        }
        String bay = request.bay() == null ? text(job, "bay") : request.bay();
        if (bay != null && !store.list(scope, """
            SELECT id FROM fleet_work_orders WHERE tenant_id=:tenant AND branch_id=:branch
                AND status IN ('IN_PROGRESS','WAITING_PARTS') AND bay=:bay
                AND lower(coalesce(workshop,''))=lower(coalesce(cast(:workshop as text),''))
            LIMIT 1
            """, "bay", bay, "workshop", job.get("workshop")).isEmpty()) {
            throw conflict("That workshop bay is occupied by another active job");
        }
        store.update(scope, """
            UPDATE fleet_work_orders SET status='IN_PROGRESS',started_at=:at,blocks_dispatch=true,
                offroad_at=COALESCE(offroad_at,:at),bay=:bay,mechanic=COALESCE(:mechanic,mechanic)
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "at", at, "bay", bay, "mechanic", clean(request.mechanic()), "id", id(job, "id"));
    }

    private void complete(WorkshopScope scope, Map<String, Object> job, JobAction request, LocalDateTime at) {
        requireStatus(text(job, "status"), "IN_PROGRESS", "Start or resume work before completing a job");
        if (request.actualLabour() == null || request.actualOther() == null || clean(request.note()) == null) {
            throw invalid("Enter the actual labour, other expenses and work performed before closing the job");
        }
        UUID jobId = id(job, "id");
        parts.releaseJobReservations(scope, jobId);
        store.update(scope, """
            UPDATE fleet_work_orders SET status='COMPLETED',finished_at=:at,actual_labour=:labour,actual_other=:other,completion_note=:note
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "at", at, "labour", request.actualLabour(), "other", request.actualOther(), "note", clean(request.note()), "id", jobId);
        recordCost(scope, job, "LABOUR", "WORKSHOP_LABOUR", request.actualLabour(), at);
        recordCost(scope, job, "MAINTENANCE", "WORKSHOP_EXPENSE", request.actualOther(), at);
    }

    private void cancel(WorkshopScope scope, UUID jobId, String note, LocalDateTime at) {
        if (clean(note) == null) throw invalid("Enter a cancellation reason");
        parts.requireNoOutstandingIssues(scope, jobId);
        parts.releaseJobReservations(scope, jobId);
        store.update(scope, """
            UPDATE fleet_work_orders SET status='CANCELLED',finished_at=:at,completion_note=:note
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "at", at, "note", clean(note), "id", jobId);
    }

    private void updateRecovery(WorkshopScope scope, Map<String, Object> job, JobAction request) {
        if (job.get("breakdownAt") == null) {
            throw invalid("Recovery options apply to a breakdown report");
        }
        boolean replacementNeeded = request.replacementNeeded() == null
            ? Boolean.TRUE.equals(job.get("replacementNeeded")) : request.replacementNeeded();
        UUID candidate = request.replacementVehicleId();
        if (candidate != null) {
            if (candidate.equals(id(job, "vehicleId")) || !replacementNeeded) {
                throw invalid("Choose a different replacement vehicle and mark replacement needed");
            }
            var vehicle = store.asset(scope, candidate, "VEHICLE");
            if (!text(vehicle, "kind").equals(text(store.asset(scope, id(job, "vehicleId"), "VEHICLE"), "kind"))) {
                throw invalid("Select a replacement of the same vehicle or trailer type");
            }
            if (store.list(scope, """
                SELECT resource_id FROM fleet_resource_readiness
                WHERE tenant_id=:tenant AND branch_id=:branch AND resource_id=:vehicle AND effective_availability='AVAILABLE'
                """, "vehicle", candidate).isEmpty()) {
                throw conflict("The selected replacement vehicle is not available");
            }
        }
        store.update(scope, """
            UPDATE fleet_work_orders SET recovery_required=COALESCE(:recovery,recovery_required),
                replacement_needed=:needed,replacement_vehicle_id=:vehicle
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "id", id(job, "id"), "recovery", request.recoveryRequired(), "needed", replacementNeeded, "vehicle", candidate);
    }

    private UUID affectedTrip(WorkshopScope scope, UUID vehicleId, UUID tripId, UUID driverId) {
        var trips = store.activeTrips(scope).stream()
            .filter(trip -> vehicleId.equals(id(trip, "vehicleId")) || vehicleId.equals(id(trip, "trailerId")))
            .toList();
        if (tripId != null) {
            var found = trips.stream().filter(trip -> tripId.equals(id(trip, "id"))).findFirst()
                .orElseThrow(() -> invalid("Select an active trip assigned to the affected vehicle"));
            if (driverId != null && !driverId.equals(id(found, "driverId")) && !driverId.equals(id(found, "helperId"))) {
                throw invalid("Driver must be assigned to the selected trip");
            }
            return tripId;
        }
        if (trips.size() == 1) {
            var found = trips.getFirst();
            if (driverId == null || driverId.equals(id(found, "driverId")) || driverId.equals(id(found, "helperId"))) {
                return id(found, "id");
            }
        }
        return null;
    }

    Map<String, Object> schedule(WorkshopScope scope, UUID scheduleId) {
        return store.get(scope, SCHEDULE_SELECT + " AND s.id=:id", "Service schedule", "id", scheduleId);
    }

    private void setStatus(WorkshopScope scope, UUID jobId, String status) {
        store.update(scope, "UPDATE fleet_work_orders SET status=:status WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id",
            "status", status, "id", jobId);
    }

    private void recordCost(WorkshopScope scope, Map<String, Object> job, String category, String source, BigDecimal amount, LocalDateTime at) {
        if (amount.signum() != 0) {
            costs.record(scope.tenantId(), scope.branchId(), id(job, "vehicleId"), category, at.toLocalDate(), amount, source, id(job, "id"), text(job, "code"));
        }
    }

    private void record(WorkshopScope scope, UUID jobId, LocalDateTime at, String action, String note) {
        store.event(scope, jobId, at, action, note);
        store.audit(scope, "fleet.work_order." + action.toLowerCase(Locale.ROOT), "fleet_work_order", jobId);
    }

    private static void requireStatus(String current, String wanted, String message) {
        if (!wanted.equals(current)) throw conflict(message);
    }

    private static BigDecimal zero(BigDecimal amount) {
        return amount == null ? BigDecimal.ZERO : amount;
    }

    private static String serviceDescription(String service) {
        return switch (service) {
            case "OIL" -> "Oil service";
            case "A_SERVICE" -> "A-service";
            case "B_SERVICE" -> "B-service";
            case "BRAKE_INSPECTION" -> "Brake inspection";
            case "TYRE_INSPECTION" -> "Tyre inspection";
            default -> "Full preventive service";
        };
    }
}
