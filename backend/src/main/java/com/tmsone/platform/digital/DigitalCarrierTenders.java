package com.tmsone.platform.digital;

import static com.tmsone.platform.digital.DigitalCarrierStore.*;

import com.tmsone.platform.digital.DigitalAccess.Scope;
import com.tmsone.platform.digital.DigitalCarrierInputs.Invitations;
import com.tmsone.platform.digital.DigitalCarrierInputs.Response;
import com.tmsone.platform.digital.DigitalCarrierInputs.Tender;
import com.tmsone.platform.digital.DigitalCarrierInputs.TenderAction;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class DigitalCarrierTenders {
    private final DigitalCarrierStore store;
    private final DigitalCarrierProfiles profiles;
    private final DigitalEvents events;

    DigitalCarrierTenders(DigitalCarrierStore store,DigitalCarrierProfiles profiles,DigitalEvents events) {
        this.store=store;
        this.profiles=profiles;
        this.events=events;
    }

    @Transactional
    Map<String,Object> save(Scope scope,UUID id,Tender input) {
        store.lock(scope);
        var trip=plannedTrip(scope,input.tripId());
        var current=now(scope);
        if (!input.responseDueAt().isAfter(current) || !input.pickupAt().isAfter(input.responseDueAt())) {
            throw invalid("The response deadline must be after now and before pickup");
        }
        String origin=(String)trip.get("origin");
        String destination=(String)trip.get("destination");
        if (clean(origin)==null || clean(destination)==null) throw invalid("Add pickup and delivery stops to the trip before tendering");
        String equipment=trip.get("equipment") == null ? "ANY" : trip.get("equipment").toString();
        Object[] values={"id",id,"trip",input.tripId(),"origin",origin,"destination",destination,
            "originId",trip.get("originLocationId"),"destinationId",trip.get("destinationLocationId"),
            "cargo",trip.get("cargoDescription"),"weight",trip.get("weightTonnes"),"equipment",equipment,
            "pickup",input.pickupAt(),"due",input.responseDueAt(),"budget",input.budget(),"currency",scope.currency(),
            "requirements",clean(input.requirements())};
        if (id == null) {
            try {
                id=store.insert(scope,"""
                    INSERT INTO digital_carrier_tenders(tenant_id,branch_id,trip_id,origin,destination,origin_location_id,
                        destination_location_id,cargo_summary,weight_tonnes,
                        equipment,pickup_at,response_due_at,budget,currency,requirements,created_by)
                    VALUES(:tenant,:branch,:trip,:origin,:destination,:originId,:destinationId,:cargo,:weight,:equipment,:pickup,:due,:budget,
                        :currency,:requirements,:actor) RETURNING id
                    """,values);
            } catch (DuplicateKeyException duplicate) {
                throw conflict("This trip already has an active tender or award");
            }
            log(scope,id,null,"CREATED",null);
        } else {
            var previous=store.tender(scope,id);
            requireStatus(previous,"DRAFT","Only draft tenders can be edited");
            if (!input.tripId().equals(previous.get("tripId"))) throw invalid("The trip cannot be changed on an existing tender");
            store.update(scope,"""
                UPDATE digital_carrier_tenders SET origin=:origin,destination=:destination,origin_location_id=:originId,
                    destination_location_id=:destinationId,cargo_summary=:cargo,weight_tonnes=:weight,
                    equipment=:equipment,pickup_at=:pickup,response_due_at=:due,budget=:budget,requirements=:requirements,updated_at=now()
                WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                """,values);
            log(scope,id,null,"UPDATED",null);
        }
        if (input.carrierIds()!=null && !input.carrierIds().isEmpty()) attachInvites(scope,id,input.carrierIds(),null);
        return store.detail(scope,id);
    }

    @Transactional
    Map<String,Object> invite(Scope scope,UUID id,Invitations input) {
        store.lock(scope);
        var tender=store.tender(scope,id);
        if (!List.of("DRAFT","OPEN").contains(tender.get("status")) || !deadline(tender).isAfter(now(scope))) {
            throw conflict("Carrier invitations require an open response window");
        }
        attachInvites(scope,id,input.carrierIds(),input.note());
        return store.detail(scope,id);
    }

    @Transactional
    Map<String,Object> uninvite(Scope scope,UUID id,UUID carrierId) {
        store.lock(scope);
        requireStatus(store.tender(scope,id),"DRAFT","Only draft tender invitations can be removed");
        int count=store.update(scope,"""
            DELETE FROM digital_tender_invitations WHERE tenant_id=:tenant AND branch_id=:branch AND tender_id=:id AND carrier_id=:carrier
            ""","id",id,"carrier",carrierId);
        if (count==0) throw invalid("The carrier was not invited");
        log(scope,id,carrierId,"INVITATION_REMOVED",null);
        return store.detail(scope,id);
    }

    @Transactional
    Map<String,Object> respond(Scope scope,UUID id,Response input) {
        store.lock(scope);
        var tender=store.tender(scope,id);
        requireStatus(tender,"OPEN","Only published tenders accept responses");
        var current=now(scope);
        if (!deadline(tender).isAfter(current)) throw conflict("The response deadline has passed");
        plannedTrip(scope,(UUID)tender.get("tripId"));
        UUID carrier=DigitalCarrierProfiles.carrierFor(scope,input.carrierId());
        requireInvitation(scope,id,carrier);
        boolean accepted="ACCEPT".equals(input.decision());
        String availability=accepted ? input.availability() : null;
        String vehicle=accepted ? clean(input.vehicleReference()) : null;
        String note=clean(input.notes());
        if ("CLARIFY".equals(input.decision()) && note==null) throw invalid("Enter the point you would like clarified");
        if (accepted) {
            profiles.requireEligibleEquipment(scope,carrier,(String)tender.get("equipment"),false);
            if (input.quotedRate()==null || availability==null) throw invalid("An acceptance requires a quoted rate and availability");
        }
        LocalDateTime revised=accepted && "REVISED_WINDOW".equals(availability) ? input.revisedPickupAt() : null;
        if ("REVISED_WINDOW".equals(availability) && (revised==null || !revised.isAfter(current))) {
            throw invalid("Enter a future revised pickup time");
        }
        UUID capacityId=accepted ? input.capacityId() : null;
        if (capacityId!=null) {
            Map<String,Object> capacity=matchingCapacity(scope,capacityId,carrier,tender,revised==null ? pickup(tender) : revised);
            String reserved=(String)capacity.get("vehicleReference");
            if (reserved!=null && vehicle!=null && !reserved.equalsIgnoreCase(vehicle)) {
                throw invalid("Select the vehicle already recorded on this capacity offer");
            }
            if (reserved!=null) vehicle=reserved;
        }
        UUID responseId=store.insert(scope,"""
            INSERT INTO digital_tender_responses(tenant_id,branch_id,tender_id,carrier_id,revision,decision,quoted_rate,capacity_id,
                vehicle_reference,availability,revised_pickup_at,notes,submitted_by)
            VALUES(:tenant,:branch,:id,:carrier,(SELECT coalesce(max(revision),0)+1 FROM digital_tender_responses
                WHERE tenant_id=:tenant AND branch_id=:branch AND tender_id=:id AND carrier_id=:carrier),
                :decision,:rate,:capacity,:vehicle,:availability,:revised,:notes,:actor) RETURNING id
            ""","id",id,"carrier",carrier,"decision",input.decision(),"rate",accepted ? input.quotedRate() : null,
            "capacity",capacityId,"vehicle",vehicle,"availability",availability,"revised",revised,"notes",note);
        store.activity(scope,id,carrier,"RESPONSE_"+input.decision(),note);
        events.record(scope,"digital.carrier.tender_responded","digital_tender_response",responseId);
        return store.detail(scope,id);
    }

    @Transactional
    Map<String,Object> action(Scope scope,UUID id,TenderAction input) {
        store.lock(scope);
        var tender=store.tender(scope,id);
        String note=clean(input.notes());
        UUID carrier=null;
        switch (input.action()) {
            case "PUBLISH" -> {
                requireStatus(tender,"DRAFT","Only a draft tender can be published");
                if (!deadline(tender).isAfter(now(scope))) throw conflict("Update the response deadline before publishing");
                plannedTrip(scope,(UUID)tender.get("tripId"));
                var invitations=store.rows(scope,"""
                    SELECT carrier_id FROM digital_tender_invitations
                    WHERE tenant_id=:tenant AND branch_id=:branch AND tender_id=:id
                    ""","id",id);
                if (invitations.isEmpty()) throw invalid("Invite at least one carrier before publishing");
                for (var invitation : invitations) profiles.requireEligibleEquipment(scope,(UUID)invitation.get("carrierId"),(String)tender.get("equipment"),false);
                setStatus(scope,id,"OPEN");
            }
            case "AWARD" -> {
                requireStatus(tender,"OPEN","Only a published tender can be awarded");
                carrier=award(scope,tender,input.responseId(),note);
                setStatus(scope,id,"AWARDED");
            }
            case "REVOKE" -> {
                requireStatus(tender,"AWARDED","Only an active award can be revoked");
                if (note==null) throw invalid("Enter the reason for revoking this award");
                plannedTrip(scope,(UUID)tender.get("tripId"));
                var previous=store.one(scope,AWARDS+" AND a.status='AWARDED'","Active award","id",id);
                carrier=(UUID)previous.get("carrierId");
                store.update(scope,"""
                    UPDATE digital_carrier_awards SET status='REVOKED',revoked_at=now(),revoked_by=:actor,revocation_reason=:note
                    WHERE tenant_id=:tenant AND branch_id=:branch AND id=:award AND status='AWARDED'
                    ""","award",previous.get("id"),"note",note);
                setStatus(scope,id,deadline(tender).isAfter(now(scope)) ? "OPEN" : "CLOSED");
            }
            case "CLOSE","CANCEL" -> {
                if (!List.of("DRAFT","OPEN").contains(tender.get("status"))) throw conflict("Only draft or open tenders can be closed or cancelled");
                if (note==null) throw invalid("Enter the reason for closing or cancelling the tender");
                setStatus(scope,id,"CANCEL".equals(input.action()) ? "CANCELLED" : "CLOSED");
            }
            case "CLARIFICATION" -> {
                requireStatus(tender,"OPEN","Clarifications are available on published tenders");
                if (note==null) throw invalid("Enter a reply for the carrier");
                carrier=DigitalCarrierProfiles.carrierFor(scope,input.carrierId());
                requireInvitation(scope,id,carrier);
            }
            default -> throw invalid("Choose a supported tender action");
        }
        log(scope,id,carrier,input.action(),note);
        return store.detail(scope,id);
    }

    private UUID award(Scope scope,Map<String,Object> tender,UUID responseId,String note) {
        UUID id=(UUID)tender.get("id");
        UUID tripId=(UUID)tender.get("tripId");
        if (responseId==null) throw invalid("Select an accepted carrier response");
        var trip=plannedTrip(scope,tripId);
        var response=store.rows(scope,RESPONSES,"id",id).stream()
            .filter(row -> responseId.equals(row.get("id")) && Boolean.TRUE.equals(row.get("current")))
            .findFirst().orElseThrow(() -> conflict("Choose the carrier's latest response"));
        UUID carrier=(UUID)response.get("carrierId");
        profiles.requireEligibleEquipment(scope,carrier,(String)tender.get("equipment"),false);
        if (!"ACCEPT".equals(response.get("decision")) || "SUBJECT_TO_CONFIRMATION".equals(response.get("availability"))) {
            throw conflict("The carrier must accept with confirmed or explicitly revised availability");
        }
        LocalDateTime when=response.get("revisedPickupAt") instanceof LocalDateTime revised ? revised : pickup(tender);
        if (!when.isAfter(now(scope)) || !when.equals(trip.get("plannedDispatchAt"))) {
            throw conflict("Align the planned trip dispatch time with the agreed pickup before awarding");
        }
        if (!DigitalCarrierRoute.matches((UUID)tender.get("originLocationId"),(String)tender.get("origin"),
                    (UUID)trip.get("originLocationId"),(String)trip.get("origin"))
                || !DigitalCarrierRoute.matches((UUID)tender.get("destinationLocationId"),(String)tender.get("destination"),
                    (UUID)trip.get("destinationLocationId"),(String)trip.get("destination"))
                || (trip.get("equipment")!=null && !tender.get("equipment").equals(trip.get("equipment")))
                || differentWeight((BigDecimal)tender.get("weightTonnes"),(BigDecimal)trip.get("weightTonnes"))) {
            throw conflict("The trip lane, weight or equipment changed. Close this tender and issue a new one");
        }
        UUID capacityId=(UUID)response.get("capacityId");
        if (capacityId!=null) {
            var capacity=matchingCapacity(scope,capacityId,carrier,tender,when);
            int allocated=store.rows(scope,"""
                SELECT a.id FROM digital_carrier_awards a
                JOIN digital_tender_responses r ON (r.tenant_id,r.branch_id,r.id)=(a.tenant_id,a.branch_id,a.response_id)
                JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(a.tenant_id,a.branch_id,a.trip_id)
                WHERE a.tenant_id=:tenant AND a.branch_id=:branch AND a.status='AWARDED' AND r.capacity_id=:capacity
                    AND t.status NOT IN ('CANCELLED','CLOSED')
                ""","capacity",capacityId).size();
            if (allocated>=(Integer)capacity.get("units")) throw conflict("The selected capacity is fully allocated");
        }
        String vehicle=(String)response.get("vehicleReference");
        if (vehicle!=null && !store.rows(scope,"""
            SELECT a.id FROM digital_carrier_awards a
            JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(a.tenant_id,a.branch_id,a.trip_id)
            WHERE a.tenant_id=:tenant AND a.branch_id=:branch AND a.carrier_id=:carrier AND a.status='AWARDED'
                AND lower(a.vehicle_reference)=lower(:vehicle) AND a.pickup_at::date=:day
                AND t.status NOT IN ('CANCELLED','CLOSED') LIMIT 1
            ""","carrier",carrier,"vehicle",vehicle,"day",when.toLocalDate()).isEmpty()) {
            throw conflict("This carrier vehicle already has an active award for the pickup date");
        }
        try {
            store.insert(scope,"""
                INSERT INTO digital_carrier_awards(tenant_id,branch_id,tender_id,trip_id,carrier_id,response_id,amount,currency,
                    pickup_at,vehicle_reference,notes,awarded_by)
                VALUES(:tenant,:branch,:id,:trip,:carrier,:response,:amount,:currency,:pickup,:vehicle,:note,:actor) RETURNING id
                ""","id",id,"trip",tripId,"carrier",carrier,"response",responseId,"amount",response.get("quotedRate"),
                "currency",tender.get("currency"),"pickup",when,"vehicle",vehicle,"note",note);
        } catch (DuplicateKeyException duplicate) {
            throw conflict("The trip already has an active carrier award");
        }
        return carrier;
    }

    private Map<String,Object> matchingCapacity(Scope scope,UUID capacityId,UUID carrier,Map<String,Object> tender,LocalDateTime when) {
        Map<String,Object> capacity=store.capacity(scope,capacityId);
        BigDecimal weight=(BigDecimal)tender.get("weightTonnes");
        String equipment=(String)capacity.get("equipment");
        if (!carrier.equals(capacity.get("carrierId")) || !"OPEN".equals(capacity.get("status"))
            || when.isBefore((LocalDateTime)capacity.get("availableFrom")) || !when.isBefore((LocalDateTime)capacity.get("availableUntil"))
            || !DigitalCarrierRoute.matches((UUID)capacity.get("originLocationId"),(String)capacity.get("origin"),
                (UUID)tender.get("originLocationId"),(String)tender.get("origin"))
            || !DigitalCarrierRoute.matches((UUID)capacity.get("destinationLocationId"),(String)capacity.get("destination"),
                (UUID)tender.get("destinationLocationId"),(String)tender.get("destination"))
            || (!"ANY".equals(equipment) && !"ANY".equals(tender.get("equipment")) && !equipment.equals(tender.get("equipment")))
            || (weight!=null && ((BigDecimal)capacity.get("payloadTonnes")).compareTo(weight)<0)) {
            throw invalid("Choose open capacity for this carrier, lane, equipment, load and pickup time");
        }
        return capacity;
    }

    private void attachInvites(Scope scope,UUID id,List<UUID> carriers,String note) {
        for (UUID carrier : new LinkedHashSet<>(carriers)) {
            profiles.requireEligible(scope,carrier);
            int inserted=store.update(scope,"""
                INSERT INTO digital_tender_invitations(tenant_id,branch_id,tender_id,carrier_id,invited_by,note)
                VALUES(:tenant,:branch,:id,:carrier,:actor,:note) ON CONFLICT DO NOTHING
                ""","id",id,"carrier",carrier,"note",clean(note));
            if (inserted>0) log(scope,id,carrier,"INVITED",note);
        }
    }

    private void requireInvitation(Scope scope, UUID id, UUID carrier) {
        store.one(scope,"""
            SELECT carrier_id FROM digital_tender_invitations
            WHERE tenant_id=:tenant AND branch_id=:branch AND tender_id=:id AND carrier_id=:carrier
            ""","Tender invitation","id",id,"carrier",carrier);
    }

    private Map<String,Object> plannedTrip(Scope scope,UUID id) {
        Map<String,Object> trip=store.one(scope,TRIPS+" AND t.id=:id","Trip","id",id);
        if ("PLANNED".equals(trip.get("status"))) return trip;
        if (!"DRAFT".equals(trip.get("status")) || trip.get("plannedDispatchAt")==null || store.rows(scope,"""
            SELECT trip_id FROM transport_schedule_subhire_trips
            WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip
            ""","trip",id).isEmpty()) {
            throw conflict("Carrier tendering requires a planned trip or a scheduled subhire draft that has not dispatched");
        }
        return trip;
    }

    private void setStatus(Scope scope,UUID id,String status) {
        store.update(scope,"""
            UPDATE digital_carrier_tenders SET status=:status,updated_at=now() WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            ""","id",id,"status",status);
    }

    private void log(Scope scope,UUID id,UUID carrier,String action,String note) {
        store.activity(scope,id,carrier,action,note);
        events.record(scope,"digital.carrier.tender_"+action.toLowerCase(Locale.ROOT),"digital_carrier_tender",id);
    }

    private static void requireStatus(Map<String,Object> row,String status,String error) {
        if (!status.equals(row.get("status"))) throw conflict(error);
    }

    private static LocalDateTime pickup(Map<String,Object> tender) { return (LocalDateTime)tender.get("pickupAt"); }
    private static LocalDateTime deadline(Map<String,Object> tender) { return (LocalDateTime)tender.get("responseDueAt"); }
    private static boolean differentWeight(BigDecimal a,BigDecimal b) {
        return a==null ? b!=null : b==null || a.compareTo(b)!=0;
    }
}
