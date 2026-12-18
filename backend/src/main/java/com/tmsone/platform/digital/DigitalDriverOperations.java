package com.tmsone.platform.digital;

import static com.tmsone.platform.digital.DigitalDriverStore.*;
import static com.tmsone.platform.digital.DigitalDriverInputs.*;

import com.tmsone.platform.digital.DigitalAccess.Scope;
import com.tmsone.platform.transport.DigitalDriverTransportBridge;
import com.tmsone.platform.transport.TransportInputs.ActionInput;
import com.tmsone.platform.transport.TransportInputs.PodInput;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
class DigitalDriverOperations {
    private final DigitalDriverStore store;
    private final DigitalDriverTransportBridge transport;
    private final DigitalEvents events;

    DigitalDriverOperations(DigitalDriverStore store, DigitalDriverTransportBridge transport, DigitalEvents events) {
        this.store=store;
        this.transport=transport;
        this.events=events;
    }

    Map<String,Object> workspace(Scope scope) {
        return store.workspace(scope);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> detail(Scope scope,UUID tripId) {
        return store.detail(scope,tripId);
    }

    @Transactional
    public Map<String,Object> action(Scope scope,UUID tripId,Action input) {
        store.lock(scope);
        var trip=store.trip(scope,tripId);
        String status=(String)trip.get("status");
        UUID driver=store.driver(scope,trip,input.driverId());
        if (Set.of("DEPART","ARRIVE_STOP","COMPLETE_STOP","REQUEST_CLOSE").contains(input.action())) {
            requireReassignmentInspection(scope,tripId,trip);
        }
        switch (input.action()) {
            case "ACKNOWLEDGE" -> acknowledge(scope,tripId,driver,status,text(input.note()));
            case "DEPART" -> depart(scope,tripId,driver,status,input);
            case "TRIP_CHECK_IN", "TRIP_CHECK_OUT" -> attendance(scope,tripId,driver,status,input);
            case "CHECK_IN" -> {
                requireActive(status);
                String location=required(input.location(),"Enter the check-in location");
                act(scope,tripId,new ActionInput("ADD_EVENT",null,"NOTE",
                    message("Driver check-in · "+location,input.note()),input.occurredAt(),null));
                events.record(scope,"driver.trip.checked_in","transport_trip",tripId);
            }
            case "ARRIVE_STOP" -> {
                requireActive(status);
                requireStop(input.stopId());
                act(scope,tripId,new ActionInput("ARRIVE_STOP",input.stopId(),null,text(input.note()),input.occurredAt(),null));
                events.record(scope,"driver.stop.arrived","transport_stop",input.stopId());
            }
            case "COMPLETE_STOP" -> completeStop(scope,tripId,driver,status,input);
            case "DELAY" -> {
                requireActive(status);
                String reason=required(input.note(),"Enter the reason for the delay");
                act(scope,tripId,new ActionInput("ADD_EVENT",input.stopId(),"DELAY",reason,input.occurredAt(),input.eta()));
                events.record(scope,"driver.trip.delayed","transport_trip",tripId);
            }
            case "UPDATE_ETA" -> {
                requireActive(status);
                if (input.eta()==null) throw invalid("Enter the estimated arrival");
                act(scope,tripId,new ActionInput("ADJUST_ETA",null,null,text(input.note()),input.occurredAt(),input.eta()));
                events.record(scope,"driver.trip.eta_updated","transport_trip",tripId);
            }
            case "REQUEST_CLOSE" -> requestClose(scope,tripId,driver,status,text(input.note()));
            case "CLOSE", "RETURN_CLOSE" -> reviewClosure(scope,tripId,status,input);
            default -> throw invalid("Choose a supported driver action");
        }
        return store.detail(scope,tripId);
    }

    private void attendance(Scope scope,UUID tripId,UUID driver,String status,Action input) {
        var state=store.attendance(scope,tripId,driver);
        boolean arriving="TRIP_CHECK_IN".equals(input.action());
        if (arriving) {
            if (state.get("checkedOutAt")!=null) {
                throw attendanceConflict("DRIVER_ALREADY_CHECKED_OUT","You have already checked out of this assignment");
            }
            if (state.get("checkedInAt")!=null) return;
            if (!ACTIVE.contains(status)) {
                throw attendanceConflict("DRIVER_CHECK_IN_REQUIRES_DISPATCH","Check in after the trip has been dispatched");
            }
        } else {
            if (state.get("checkedOutAt")!=null) return;
            if (state.get("checkedInAt")==null) {
                throw attendanceConflict("DRIVER_CHECK_IN_REQUIRED","Check in before you check out of the trip");
            }
            if (!"DELIVERED".equals(status)) {
                throw attendanceConflict("DRIVER_CHECK_OUT_REQUIRES_DELIVERY","Complete delivery before you check out of the trip");
            }
        }
        String location=text(input.location());
        String note=location==null ? text(input.note()) : message(location,input.note());
        store.update(scope,"""
            INSERT INTO transport_events(tenant_id,branch_id,trip_id,driver_id,event_type,note,occurred_at,created_at)
            SELECT :tenant,:branch,:trip,:driver,:type,:note,stamp AT TIME ZONE :zone,stamp
            FROM (SELECT clock_timestamp() AS stamp) recorded
            """,tripId,"driver",driver,"type",arriving ? "DRIVER_CHECK_IN" : "DRIVER_CHECK_OUT","note",note);
        events.record(scope,arriving ? "driver.trip.checked_in" : "driver.trip.checked_out","transport_trip",tripId);
    }

    private static ResponseStatusException attendanceConflict(String reason,String detail) {
        var error=conflict(detail);
        error.getBody().setProperty("code",reason);
        return error;
    }

    @Transactional
    public Map<String,Object> inspection(Scope scope,UUID tripId,Inspection input) {
        store.lock(scope);
        var trip=store.trip(scope,tripId);
        if (!READY_CHECK.contains(trip.get("status")) && !(ACTIVE.contains(trip.get("status")) && assignmentChanged(scope,tripId))) {
            throw conflict("Complete the pre-trip inspection after planning and before departure");
        }
        UUID driver=store.driver(scope,trip,input.driverId());
        String note=text(input.note());
        if (!(input.tyresOk() && input.brakesOk() && input.lightsOk() && input.paperworkOk() && input.loadSecure()) && note==null) {
            throw invalid("Describe the checks that need attention");
        }
        UUID id=store.id(scope,"""
            INSERT INTO digital_driver_inspections(tenant_id,branch_id,trip_id,driver_id,tyres_ok,brakes_ok,lights_ok,
                paperwork_ok,load_secure,note,recorded_by)
            VALUES(:tenant,:branch,:trip,:driver,:tyres,:brakes,:lights,:paperwork,:load,:note,:actor) RETURNING id
            """,tripId,"driver",driver,"tyres",input.tyresOk(),"brakes",input.brakesOk(),"lights",input.lightsOk(),
            "paperwork",input.paperworkOk(),"load",input.loadSecure(),"note",note);
        events.record(scope,"driver.inspection.recorded","driver_inspection",id);
        return store.detail(scope,tripId);
    }

    @Transactional
    public Map<String,Object> incident(Scope scope,UUID tripId,Incident input) {
        store.lock(scope);
        var trip=store.trip(scope,tripId);
        requireActive((String)trip.get("status"));
        UUID driver=store.driver(scope,trip,input.driverId());
        LocalDateTime occurred=input.occurredAt()==null ? now(scope) : input.occurredAt();
        String note="Driver incident · "+input.incidentType()+" · "+input.severity()+" · "+input.location().strip();
        act(scope,tripId,new ActionInput("ADD_EVENT",null,"NOTE",note,occurred,null));
        UUID id=store.id(scope,"""
            INSERT INTO digital_driver_incidents(tenant_id,branch_id,trip_id,driver_id,incident_type,severity,location,
                details,occurred_at,created_by)
            VALUES(:tenant,:branch,:trip,:driver,:type,:severity,:location,:details,:occurred,:actor) RETURNING id
            """,tripId,"driver",driver,"type",input.incidentType(),"severity",input.severity(),"location",input.location().strip(),
            "details",input.details().strip(),"occurred",occurred);
        events.record(scope,"driver.incident.reported","driver_incident",id);
        return store.detail(scope,tripId);
    }

    @Transactional
    public Map<String,Object> resolveIncident(Scope scope,UUID tripId,UUID incidentId,Resolution input) {
        requireInternal(scope);
        store.lock(scope);
        store.trip(scope,tripId);
        int changed=store.update(scope,"""
            UPDATE digital_driver_incidents
            SET status='RESOLVED',resolution_note=:note,resolved_by=:actor,resolved_at=now()
            WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip AND id=:id AND status='OPEN'
            """,tripId,"id",incidentId,"note",input.note().strip());
        if (changed==0) throw conflict("The incident is unavailable for resolution");
        events.record(scope,"driver.incident.resolved","driver_incident",incidentId);
        return store.detail(scope,tripId);
    }

    @Transactional
    public Map<String,Object> message(Scope scope,UUID tripId,Message input) {
        store.lock(scope);
        store.trip(scope,tripId);
        UUID id=store.id(scope,"""
            INSERT INTO digital_driver_messages(tenant_id,branch_id,trip_id,actor_id,sender_kind,message)
            VALUES(:tenant,:branch,:trip,:actor,:kind,:message) RETURNING id
            """,tripId,"kind",scope.internal() ? "DISPATCH" : "DRIVER","message",input.message().strip());
        events.record(scope,"driver.message.recorded","driver_message",id);
        return store.detail(scope,tripId);
    }

    @Transactional
    public Map<String,Object> proof(Scope scope,UUID tripId,UUID orderId,PodInput input,MultipartFile file) {
        store.lock(scope);
        var trip=store.trip(scope,tripId);
        requireReassignmentInspection(scope,tripId,trip);
        requireOrder(scope,tripId,orderId);
        if (transport.recordPod(scope.tenant(),scope.branch(),scope.actor(),tripId,orderId,input,file)) {
            events.record(scope,"driver.proof.recorded","transport_order",orderId);
        }
        return store.detail(scope,tripId);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public DigitalFiles.FileData download(Scope scope,UUID tripId,UUID fileId,boolean proof) {
        store.trip(scope,tripId);
        if (proof) requireOrder(scope,tripId,fileId);
        else store.requireDocument(scope,tripId,fileId);
        var file=proof ? transport.proof(scope.tenant(),scope.branch(),scope.actor(),tripId,fileId)
            : transport.tripDocument(scope.tenant(),scope.branch(),scope.actor(),tripId,fileId);
        return new DigitalFiles.FileData(file.fileName(),file.contentType(),file.bytes());
    }

    private void acknowledge(Scope scope,UUID tripId,UUID driver,String status,String note) {
        if (!READY_CHECK.contains(status) && !ACTIVE.contains(status)) throw conflict("This trip is no longer accepting acknowledgement");
        UUID id=store.id(scope,"""
            INSERT INTO digital_driver_acknowledgements(tenant_id,branch_id,trip_id,driver_id,acknowledged_by,note)
            VALUES(:tenant,:branch,:trip,:driver,:actor,:note)
            ON CONFLICT(tenant_id,branch_id,trip_id,driver_id) DO UPDATE
                SET acknowledged_at=clock_timestamp(), acknowledged_by=excluded.acknowledged_by,note=excluded.note
            WHERE digital_driver_acknowledgements.acknowledged_at < (
                SELECT max(created_at) FROM transport_assignment_changes
                WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip)
            RETURNING id
            """,tripId,"driver",driver,"note",note);
        if (id!=null) events.record(scope,"driver.trip.acknowledged","transport_trip",tripId);
    }

    private boolean assignmentChanged(Scope scope, UUID tripId) {
        return store.first(scope,"""
            SELECT id FROM transport_assignment_changes WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip
            ORDER BY created_at DESC LIMIT 1
            """,tripId)!=null;
    }

    private void requireReassignmentInspection(Scope scope, UUID tripId, Map<String,Object> trip) {
        if (scope.internal()) return;
        var check=store.first(scope,"""
            SELECT EXISTS (
                SELECT 1 FROM digital_driver_acknowledgements a
                WHERE a.tenant_id=:tenant AND a.branch_id=:branch AND a.trip_id=:trip AND a.driver_id=:driver
                  AND a.acknowledged_at>=c.created_at
            ) AND coalesce((
                SELECT i.passed FROM digital_driver_inspections i
                WHERE i.tenant_id=:tenant AND i.branch_id=:branch AND i.trip_id=:trip AND i.driver_id=:driver
                  AND i.recorded_at>=c.created_at ORDER BY i.recorded_at DESC,i.id DESC LIMIT 1
            ),false) AS ready
            FROM transport_assignment_changes c WHERE c.tenant_id=:tenant AND c.branch_id=:branch AND c.trip_id=:trip
            ORDER BY c.created_at DESC,c.id DESC LIMIT 1
            """,tripId,"driver",trip.get("driverId"));
        if (check!=null && !Boolean.TRUE.equals(check.get("ready"))) {
            throw conflict("The assigned primary driver must acknowledge the reassignment and record a new passing safety inspection");
        }
    }

    private void depart(Scope scope,UUID tripId,UUID driver,String status,Action input) {
        if ("DISPATCHED".equals(status)) {
            var acknowledgement=store.first(scope,"""
                SELECT id FROM digital_driver_acknowledgements
                WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip AND driver_id=:driver
                """,tripId,"driver",driver);
            var inspection=store.first(scope,"""
                SELECT passed FROM digital_driver_inspections
                WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip AND driver_id=:driver
                ORDER BY recorded_at DESC,id DESC LIMIT 1
                """,tripId,"driver",driver);
            if (acknowledgement==null || inspection==null || !Boolean.TRUE.equals(inspection.get("passed"))) {
                throw conflict("Accept the trip and pass the pre-trip inspection before departure");
            }
        }
        act(scope,tripId,new ActionInput("DEPART",null,null,text(input.note()),input.occurredAt(),input.eta()));
        events.record(scope,"driver.trip.departed","transport_trip",tripId);
    }

    private void completeStop(Scope scope,UUID tripId,UUID driver,String status,Action input) {
        requireActive(status);
        requireStop(input.stopId());
        var stop=store.one(scope,"""
            SELECT type,quantity FROM transport_stops
            WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip AND id=:stop
            ""","Trip stop",tripId,"stop",input.stopId());
        boolean pickup="PICKUP".equals(stop.get("type"));
        if (pickup && input.loadedQuantity()==null) throw invalid("Enter the quantity loaded at pickup");
        if (!pickup && input.loadedQuantity()!=null) throw invalid("Loaded quantity is recorded at pickup stops");
        String note=text(input.note());
        if (pickup) note=message("Loaded quantity · "+input.loadedQuantity().stripTrailingZeros().toPlainString(),note);
        act(scope,tripId,new ActionInput("COMPLETE_STOP",input.stopId(),null,note,input.occurredAt(),null));
        if (pickup) store.update(scope,"""
            INSERT INTO digital_driver_pickup_quantities(tenant_id,branch_id,trip_id,stop_id,driver_id,loaded_quantity,recorded_by)
            VALUES(:tenant,:branch,:trip,:stop,:driver,:quantity,:actor)
            """,tripId,"stop",input.stopId(),"driver",driver,"quantity",input.loadedQuantity());
        events.record(scope,"driver.stop.completed","transport_stop",input.stopId());
    }

    private void requestClose(Scope scope,UUID tripId,UUID driver,String status,String note) {
        if (!"DELIVERED".equals(status)) throw conflict("Complete all stops and proofs before requesting trip closure");
        UUID id=store.id(scope,"""
            INSERT INTO digital_driver_closures(tenant_id,branch_id,trip_id,driver_id,status,request_note,requested_by)
            VALUES(:tenant,:branch,:trip,:driver,'REQUESTED',:note,:actor)
            ON CONFLICT(tenant_id,branch_id,trip_id) DO UPDATE
                SET driver_id=excluded.driver_id,status='REQUESTED',request_note=excluded.request_note,
                    requested_by=excluded.requested_by,requested_at=now(),review_note=NULL,reviewed_by=NULL,reviewed_at=NULL
            WHERE digital_driver_closures.status='RETURNED' RETURNING id
            """,tripId,"driver",driver,"note",note);
        if (id==null) throw conflict("A closure request is already recorded");
        events.record(scope,"driver.closure.requested","transport_trip",tripId);
    }

    private void reviewClosure(Scope scope,UUID tripId,String status,Action input) {
        requireInternal(scope);
        if (!"DELIVERED".equals(status)) throw conflict("Only a delivered trip can be closed");
        boolean close="CLOSE".equals(input.action());
        String note=close ? text(input.note()) : required(input.note(),"Enter the reason for returning the closure request");
        int changed=store.update(scope,"""
            UPDATE digital_driver_closures SET status=:status,review_note=:note,reviewed_by=:actor,reviewed_at=now()
            WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip AND status='REQUESTED'
            """,tripId,"status",close ? "CLOSED" : "RETURNED","note",note);
        if (changed==0) throw conflict("There is no pending closure request");
        if (close) act(scope,tripId,new ActionInput("CLOSE",null,null,note,input.occurredAt(),null));
        events.record(scope,close ? "driver.closure.closed" : "driver.closure.returned","transport_trip",tripId);
    }

    private void requireOrder(Scope scope,UUID tripId,UUID orderId) {
        store.one(scope,"""
            SELECT order_id FROM transport_trip_orders
            WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip AND order_id=:orderId
            ""","Assigned order",tripId,"orderId",orderId);
    }

    private void act(Scope scope,UUID tripId,ActionInput action) {
        transport.act(scope.tenant(),scope.branch(),scope.actor(),tripId,action);
    }

    static void requireInternal(Scope scope) {
        if (!scope.internal()) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Dispatch access is required");
    }

    private static void requireActive(String status) {
        if (!ACTIVE.contains(status)) throw conflict("This update is available for a dispatched trip");
    }

    private static void requireStop(UUID stopId) {
        if (stopId==null) throw invalid("Select the next stop");
    }

    private static String message(String summary,String notes) {
        return text(notes)==null ? summary : summary+" · "+text(notes);
    }
}
