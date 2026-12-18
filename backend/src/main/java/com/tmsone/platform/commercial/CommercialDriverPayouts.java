package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialBillingStore.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
class CommercialDriverPayouts {
    private static final String ASSIGNMENTS = """
        WITH history AS (
            SELECT id,old_vehicle_id,old_driver_id,new_driver_id,reason,created_at,
                lag(created_at) OVER (ORDER BY created_at,id) AS started_at
            FROM transport_assignment_changes WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip
        ), latest AS (
            SELECT id,reason,created_at FROM history ORDER BY created_at DESC,id DESC LIMIT 1
        ), eligible AS (
            SELECT 'PRIOR_PRIMARY' AS role,old_driver_id AS driver_id,old_vehicle_id AS vehicle_id,
                started_at AS assigned_from,created_at AS assigned_until,id AS change_id,reason
            FROM history
            UNION ALL
            SELECT 'CURRENT_PRIMARY',t.driver_id,t.vehicle_id,l.created_at,NULL,l.id,l.reason
            FROM transport_trips t LEFT JOIN latest l ON true WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.id=:trip
            UNION ALL
            SELECT 'HELPER',t.helper_id,t.vehicle_id,NULL,NULL,NULL,NULL
            FROM transport_trips t WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.id=:trip
        )
        SELECT e.role,e.driver_id,e.vehicle_id,v.code AS vehicle_code,e.assigned_from,e.assigned_until,e.change_id,e.reason,
            d.name AS driver_name,d.code AS driver_code,d.pay_basis,d.pay_rate,
            EXISTS(SELECT 1 FROM commercial_settlements s WHERE s.tenant_id=:tenant AND s.branch_id=:branch
                AND s.trip_id=:trip AND s.payee_type='DRIVER' AND s.driver_id=d.id AND s.status<>'VOID') AS reserved
        FROM eligible e JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id)=(:tenant,:branch,e.driver_id) AND d.kind='DRIVER'
        LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(:tenant,:branch,e.vehicle_id)
        ORDER BY d.name,d.id,e.assigned_until NULLS LAST,e.role
        """;
    private final CommercialBillingStore store;
    private final ObjectMapper json;

    CommercialDriverPayouts(CommercialBillingStore store, ObjectMapper json) {
        this.store = store;
        this.json = json;
    }

    Crew crew(Scope scope, UUID trip) {
        var rows = store.rows(scope, ASSIGNMENTS, "trip", trip);
        var people = new java.util.LinkedHashMap<UUID,Payee>();
        for (var row : rows) {
            UUID id = (UUID) row.get("driverId");
            Payee payee = people.computeIfAbsent(id, key -> new Payee(id,(String) row.get("driverName"),(String) row.get("driverCode"),
                (String) row.get("payBasis"),decimal(row,"payRate"),Boolean.TRUE.equals(row.get("reserved")),new ArrayList<>()));
            payee.assignments().add(new Assignment((String) row.get("role"),(UUID) row.get("vehicleId"),(String) row.get("vehicleCode"),
                instantText(row.get("assignedFrom")),instantText(row.get("assignedUntil")),(UUID) row.get("changeId"),(String) row.get("reason")));
        }
        return new Crew(changedPrimary(scope,trip),List.copyOf(people.values()));
    }

    private static String instantText(Object value) {
        return value instanceof Instant at ? at.toString() : value == null ? null : value.toString();
    }

    boolean changedPrimary(Scope scope, UUID trip) {
        return Boolean.TRUE.equals(store.one(scope,"Trip work history","""
            SELECT EXISTS (SELECT 1 FROM transport_assignment_changes
                WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip AND old_driver_id<>new_driver_id) AS changed
            """, "trip", trip).get("changed"));
    }

    Booking book(Crew crew, CommercialBillingInputs.Settlement request) {
        if (request.driverId() == null) throw invalid("Select an eligible trip driver or helper");
        Payee driver = crew.drivers().stream().filter(item -> item.id().equals(request.driverId())).findFirst()
            .orElseThrow(() -> invalid("Select a driver supported by this trip's current assignment or audited reassignment history"));
        if (driver.reserved()) throw conflict("This trip already has an active settlement for the selected payee");
        var vehicles = driver.assignments().stream().map(Assignment::vehicleId).filter(java.util.Objects::nonNull).distinct().toList();
        UUID vehicle = request.costVehicleId();
        if (vehicle != null && !vehicles.contains(vehicle)) throw invalid("Select a vehicle from this driver's assignment history");
        if (vehicle == null && vehicles.size() > 1) throw invalid("Select the vehicle that will own this payout in profitability");
        if (vehicle == null && !vehicles.isEmpty()) vehicle = vehicles.getFirst();
        String split = request.driverSplitBasis();
        if (crew.splitRequired() && split == null) throw invalid("Choose an allocated amount or verified metered units for each driver on this reassigned trip");
        if (split != null) validateSplit(request,split,vehicle);
        String evidence = split != null || driver.assignments().stream().anyMatch(item -> item.changeId()!=null)
            ? json.writeValueAsString(driver.assignments()) : null;
        return new Booking(driver.name(),vehicle,split,evidence);
    }

    private static void validateSplit(CommercialBillingInputs.Settlement request, String split, UUID vehicle) {
        if (vehicle == null || clean(request.sourceReference()) == null || clean(request.notes()) == null) {
            throw invalid("Enter the cost vehicle, supporting reference and the reason for this driver's specific payout");
        }
        boolean valid = switch (split) {
            case "ALLOCATED_FIXED" -> "FIXED".equals(request.payBasis()) && request.units().compareTo(BigDecimal.ONE)==0;
            case "ACTUAL_METERED" -> List.of("PER_KM","HOURLY","PER_DAY").contains(request.payBasis());
            default -> false;
        };
        if (!valid) throw invalid("Use a fixed allocated amount or actual kilometres, hours or days for the selected driver");
    }

    List<Map<String,Object>> evidence(Scope scope, UUID id) {
        return store.rows(scope,"""
            SELECT x.role,x."vehicleId" AS vehicle_id,x."vehicleCode" AS vehicle_code,x."assignedFrom" AS assigned_from,
                x."assignedUntil" AS assigned_until,x."changeId" AS change_id,x.reason
            FROM commercial_settlements s CROSS JOIN LATERAL jsonb_to_recordset(s.driver_assignment_evidence) AS x(
                role text,"vehicleId" uuid,"vehicleCode" text,"assignedFrom" timestamptz,"assignedUntil" timestamptz,"changeId" uuid,reason text)
            WHERE s.tenant_id=:tenant AND s.branch_id=:branch AND s.id=:id
            ""","id",id);
    }

    record Crew(boolean splitRequired,List<Payee> drivers) { }
    record Payee(UUID id,String name,String code,String payBasis,BigDecimal payRate,boolean reserved,List<Assignment> assignments) { }
    record Assignment(String role,UUID vehicleId,String vehicleCode,String assignedFrom,String assignedUntil,UUID changeId,String reason) { }
    record Booking(String payeeName,UUID vehicleId,String splitBasis,String evidence) { }
}
