package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportCatalog.invalid;
import static com.tmsone.platform.transport.TransportScheduleTypes.*;
import static com.tmsone.platform.transport.TransportStore.*;

import com.tmsone.platform.digital.DigitalCarrierRoute;
import com.tmsone.platform.fleet.DriverAvailabilityCalendar;
import com.tmsone.platform.fleet.DriverAvailabilityCalendar.Period;
import com.tmsone.platform.transport.TransportBookings.Booking;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
class TransportSchedulePlanner {
    private final TransportStore store;
    private final TransportBookings bookings;
    private final DriverAvailabilityCalendar calendar;

    TransportSchedulePlanner(TransportStore store, TransportBookings bookings, DriverAvailabilityCalendar calendar) {
        this.store=store;
        this.bookings=bookings;
        this.calendar=calendar;
    }

    Plan plan(TransportScope scope,Input input) {
        var now=store.localNow(scope);
        var rows=orders(scope,input);
        var resources=input.mode()==Mode.SUBHIRE ? List.<Map<String,Object>>of() : resources(scope);
        var carriers=input.mode()==Mode.OWN_FLEET ? List.<Map<String,Object>>of() : carriers(scope,now);
        var assignments=new ArrayList<Booking>();
        var timeHolds=new ArrayList<Booking>();
        Map<UUID,List<Period>> periods=Map.of();
        if (input.mode()!=Mode.SUBHIRE && !rows.isEmpty()) {
            var earliest=timestamp(rows.getFirst(),"pickupAt");
            var lastStart=timestamp(rows.getLast(),"pickupAt");
            var lastEnd=rows.stream().map(row->job(row,input.durationMinutes()).finish()).max(LocalDateTime::compareTo).orElseThrow();
            assignments.addAll(bookings.assignments(scope.tenantId(),scope.branchId(), earliest.toLocalDate().minusDays(6).atStartOfDay(),
                lastStart.toLocalDate().plusDays(1).atStartOfDay()));
            timeHolds.addAll(bookings.reservations(scope.tenantId(),scope.branchId()));
            periods=calendar.periodsForScheduling(scope.tenantId(),scope.branchId(),earliest,lastEnd);
        }
        var remaining=new HashMap<UUID,Integer>();
        var lines=new ArrayList<Line>();
        for (var row : rows) {
            Job job=job(row,input.durationMinutes());
            if (!eligible(row)) {
                lines.add(line(job,Allocation.UNASSIGNED,null,null,null,null,Reason.ORDER_UNAVAILABLE));
            } else if (!job.pickup().isAfter(now)) {
                lines.add(line(job,Allocation.UNASSIGNED,null,null,null,null,Reason.PICKUP_PASSED));
            } else if (job.deadline()!=null && job.arrival().isAfter(job.deadline())) {
                lines.add(line(job,Allocation.UNASSIGNED,null,null,null,null,Reason.DELIVERY_WINDOW));
            } else {
                lines.add(allocate(job,input,now,resources,timeHolds,assignments,periods,carriers,remaining));
            }
        }
        return new Plan(lines);
    }

    private Line allocate(Job job,Input input,LocalDateTime now,List<Map<String,Object>> resources,List<Booking> holds,
            List<Booking> assignments,Map<UUID,List<Period>> periods,List<Map<String,Object>> carriers,Map<UUID,Integer> remaining) {
        if (input.mode()!=Mode.SUBHIRE) {
            var vehicle=resources.stream().filter(resource->compatibleVehicle(resource,job) && available(resource,job,holds))
                .min(Comparator.<Map<String,Object>,BigDecimal>comparing(resource->amount(resource,"capacityTonnes"))
                    .thenComparing(resource->string(resource,"code"))).orElse(null);
            var driver=resources.stream().filter(resource->"DRIVER".equals(resource.get("kind"))
                && resource.get("expiryDate")!=null && available(resource,job,holds) && onCalendar(resource,job,periods))
                .min(Comparator.<Map<String,Object>>comparingLong(resource->scheduledMinutes(uuid(resource,"id"),job,assignments))
                    .thenComparing(resource->string(resource,"code"))
                    .thenComparing(resource->uuid(resource,"id"))).orElse(null);
            if (vehicle!=null && driver!=null) {
                var assigned = new Booking(null,null,"DRAFT",uuid(vehicle,"id"),null,uuid(driver,"id"),null,null,job.pickup(),job.finish());
                holds.add(assigned);
                assignments.add(assigned);
                return line(job,Allocation.OWN_FLEET,vehicle,driver,null,null,null);
            }
        }
        if (input.mode()==Mode.OWN_FLEET) return line(job,Allocation.UNASSIGNED,null,null,null,null,Reason.FLEET_UNAVAILABLE);
        var due=job.pickup().minusMinutes(input.tenderLeadMinutes());
        if (!due.isAfter(now)) return line(job,Allocation.UNASSIGNED,null,null,null,null,Reason.TENDER_DEADLINE);
        var offer=carriers.stream().filter(row->matchesCarrier(row,job)
            && remaining.computeIfAbsent(uuid(row,"id"),unused->((Number)row.get("remainingUnits")).intValue())>0)
            .min(Comparator.<Map<String,Object>,BigDecimal>comparing(row->amount(row,"payloadTonnes"))
                .thenComparing(row->string(row,"carrier"))
                .thenComparing(row->uuid(row,"id"))).orElse(null);
        if (offer==null) return line(job,Allocation.UNASSIGNED,null,null,null,null,Reason.NO_CARRIER_CAPACITY);
        remaining.computeIfPresent(uuid(offer,"id"),(id,count)->count-1);
        return line(job,Allocation.SUBHIRE,null,null,offer,due,null);
    }

    private static boolean eligible(Map<String,Object> row) {
        return "BOOKED".equals(row.get("status")) && row.get("loadId")==null && row.get("tripId")==null;
    }

    private static boolean compatibleVehicle(Map<String,Object> row,Job job) {
        return "VEHICLE".equals(row.get("kind")) && !"SUBCONTRACTED".equals(row.get("ownership"))
            && compatible(string(row,"equipment"),job.equipment())
            && amount(row,"capacityTonnes").signum()>0 && amount(row,"capacityTonnes").compareTo(job.weight())>=0
            && (job.pallets().signum()==0 || amount(row,"capacityPallets").compareTo(job.pallets())>=0);
    }

    private static boolean available(Map<String,Object> row,Job job,List<Booking> holds) {
        UUID id=uuid(row,"id");
        LocalDate day=job.finish().minusNanos(1).toLocalDate();
        return validThrough(row,"expiryDate",day) && validThrough(row,"insuranceExpiry",day)
            && validThrough(row,"medicalExpiry",day)
            && (row.get("blockingDueOn")==null || ((LocalDate)row.get("blockingDueOn")).isAfter(day))
            && holds.stream().noneMatch(hold->hold.overlaps(id,job.pickup(),job.finish()));
    }

    private static boolean matchesCarrier(Map<String,Object> row,Job job) {
        return DigitalCarrierRoute.matches(job.originId(),job.origin(),uuid(row,"originLocationId"),string(row,"origin"))
            && DigitalCarrierRoute.matches(job.destinationId(),job.destination(),uuid(row,"destinationLocationId"),string(row,"destination"))
            && compatible(string(row,"equipment"),job.equipment())
            && amount(row,"payloadTonnes").compareTo(job.weight())>=0
            && !job.pickup().isBefore(timestamp(row,"availableFrom")) && !job.finish().isAfter(timestamp(row,"availableUntil"))
            && validThrough(row,"licenceExpiresOn",job.finish().minusNanos(1).toLocalDate())
            && validThrough(row,"insuranceExpiresOn",job.finish().minusNanos(1).toLocalDate());
    }

    private static boolean onCalendar(Map<String,Object> driver,Job job,Map<UUID,List<Period>> periods) {
        return DriverAvailabilityCalendar.available(periods.getOrDefault(uuid(driver,"id"),List.of()),
            shiftTime(driver.get("shiftStart")),shiftTime(driver.get("shiftEnd")),job.pickup(),job.finish());
    }

    private static LocalTime shiftTime(Object value) {
        return switch (value) {
            case java.sql.Time time -> time.toLocalTime();
            case LocalTime time -> time;
            case null, default -> null;
        };
    }

    private static long scheduledMinutes(UUID driver,Job job,List<Booking> assignments) {
        var day = job.pickup().toLocalDate();
        var begin = day.minusDays(6).atStartOfDay();
        var end = day.plusDays(1).atStartOfDay();
        long spent = 0;
        for (var assigned : assignments) {
            if (!(driver.equals(assigned.driverId()) || driver.equals(assigned.helperId())) || assigned.startsAt()==null
                    || assigned.endsAt()==null || !assigned.startsAt().isBefore(end) || !assigned.endsAt().isAfter(begin)) continue;
            var start = assigned.startsAt().isAfter(begin) ? assigned.startsAt() : begin;
            var finish = assigned.endsAt().isBefore(end) ? assigned.endsAt() : end;
            spent += Math.max(0,Duration.between(start,finish).toMinutes());
        }
        return spent;
    }

    private static boolean validThrough(Map<String,Object> row,String key,LocalDate day) {
        return row.get(key)==null || !((LocalDate)row.get(key)).isBefore(day);
    }

    private static boolean compatible(String resource,String requested) {
        return resource==null || "ANY".equals(resource) || "ANY".equals(requested) || resource.equals(requested);
    }

    private List<Map<String,Object>> orders(TransportScope scope,Input input) {
        String placeholders=String.join(",",Collections.nCopies(input.orderIds().size(),"?"));
        var orders=store.rows(scope,"""
            SELECT id,reference,status,trip_id,load_id,pickup_location,delivery_location,pickup_at,delivery_at,
                equipment,weight_tonnes,quantity,unit,updated_at,
                CAST(master_data->>'pickupLocationId' AS uuid) AS origin_location_id,
                CAST(master_data->>'deliveryLocationId' AS uuid) AS destination_location_id,
                (master_snapshot #>> '{lane,details,transitMinutes}')::numeric AS standard_transit_minutes,
                CASE WHEN master_snapshot #>> '{pickupLocation,id}' IS NOT NULL
                    AND lower(master_snapshot #>> '{pickupLocation,name}')=lower(trim(pickup_location))
                    THEN (master_snapshot #>> '{pickupLocation,details,dwellMinutes}')::numeric ELSE 0 END AS pickup_dwell_minutes,
                CASE WHEN master_snapshot #>> '{deliveryLocation,id}' IS NOT NULL
                    AND lower(master_snapshot #>> '{deliveryLocation,name}')=lower(trim(delivery_location))
                    THEN (master_snapshot #>> '{deliveryLocation,details,dwellMinutes}')::numeric ELSE 0 END AS delivery_dwell_minutes
            FROM transport_orders WHERE tenant_id=? AND branch_id=? AND id IN (
            """+placeholders+"""
            ) ORDER BY pickup_at,delivery_at NULLS LAST,reference,id
            """,input.orderIds().toArray());
        if (orders.size()!=input.orderIds().size()) throw invalid("Choose orders within the selected branch");
        return orders;
    }

    private List<Map<String,Object>> resources(TransportScope scope) {
        return store.rows(scope,"""
            SELECT r.id,r.code,r.name,r.kind,r.equipment,r.ownership,r.capacity_tonnes,r.capacity_pallets,
                r.expiry_date,r.insurance_expiry,r.medical_expiry,s.blocking_due_on,r.shift_start,r.shift_end
            FROM transport_resources r JOIN fleet_resource_readiness s
                ON (s.tenant_id,s.branch_id,s.resource_id)=(r.tenant_id,r.branch_id,r.id)
            WHERE r.tenant_id=? AND r.branch_id=? AND r.kind IN ('VEHICLE','DRIVER') AND s.effective_availability='AVAILABLE'
            ORDER BY r.code,r.id
            """);
    }

    private List<Map<String,Object>> carriers(TransportScope scope,LocalDateTime now) {
        return store.rows(scope,"""
            SELECT a.id,a.carrier_id,c.name AS carrier,a.origin,a.destination,a.origin_location_id,a.destination_location_id,
                a.equipment,a.available_from,a.available_until,
                a.payload_tonnes,c.licence_expires_on,c.insurance_expires_on,
                a.units-(SELECT count(*) FROM digital_carrier_awards award
                    JOIN digital_tender_responses res ON (res.tenant_id,res.branch_id,res.id)=(award.tenant_id,award.branch_id,award.response_id)
                    JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(award.tenant_id,award.branch_id,award.trip_id)
                    WHERE (award.tenant_id,award.branch_id,res.capacity_id)=(a.tenant_id,a.branch_id,a.id)
                    AND award.status='AWARDED' AND t.status NOT IN ('CANCELLED','CLOSED')) AS remaining_units
            FROM digital_carrier_capacity a JOIN digital_carriers c
              ON (c.tenant_id,c.branch_id,c.id)=(a.tenant_id,a.branch_id,a.carrier_id)
            WHERE a.tenant_id=? AND a.branch_id=? AND a.status='OPEN' AND a.available_until>? AND c.status='ACTIVE'
              AND c.licence_expires_on>=? AND c.insurance_expires_on>=?
              AND (cardinality(c.equipment_capabilities)=0 OR a.equipment=ANY(c.equipment_capabilities))
            """,now,now.toLocalDate(),now.toLocalDate());
    }

    private static Job job(Map<String,Object> order,int duration) {
        var pickup=timestamp(order,"pickupAt");
        int transit=order.get("standardTransitMinutes") instanceof Number minutes?Math.max(1,minutes.intValue()):duration;
        var arrival=pickup.plusMinutes(transit).plusMinutes(amount(order,"pickupDwellMinutes").longValue());
        var finish=arrival.plusMinutes(amount(order,"deliveryDwellMinutes").longValue());
        String unit=string(order,"unit");
        var pallets=unit!=null && ("PALLET".equalsIgnoreCase(unit) || "PALLETS".equalsIgnoreCase(unit))
            ? amount(order,"quantity") : BigDecimal.ZERO;
        return new Job(uuid(order,"id"),string(order,"reference"),string(order,"pickupLocation"),string(order,"deliveryLocation"),
            uuid(order,"originLocationId"),uuid(order,"destinationLocationId"),
            string(order,"equipment"),pickup,arrival,finish,timestamp(order,"deliveryAt"),string(order,"updatedAt"),
            amount(order,"weightTonnes"),pallets);
    }

    private static Line line(Job job,Allocation allocation,Map<String,Object> vehicle,Map<String,Object> driver,
            Map<String,Object> offer,LocalDateTime due,Reason reason) {
        return new Line(job.id(),job.reference(),job.origin(),job.destination(),job.equipment(),job.pickup().toString(),job.arrival().toString(),
            job.deadline()==null ? null : job.deadline().toString(),job.version(),allocation,
            vehicle==null ? null : uuid(vehicle,"id"),vehicle==null ? null : string(vehicle,"code")+" · "+string(vehicle,"name"),
            driver==null ? null : uuid(driver,"id"),driver==null ? null : string(driver,"name"),
            offer==null ? null : uuid(offer,"carrierId"),offer==null ? null : string(offer,"carrier"),
            offer==null ? null : uuid(offer,"id"),due==null ? null : due.toString(),reason);
    }

    private record Job(UUID id,String reference,String origin,String destination,UUID originId,UUID destinationId,String equipment,LocalDateTime pickup,
                       LocalDateTime arrival,LocalDateTime finish,LocalDateTime deadline,String version,BigDecimal weight,BigDecimal pallets) { }

}
