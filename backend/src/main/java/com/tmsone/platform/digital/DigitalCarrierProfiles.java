package com.tmsone.platform.digital;

import static com.tmsone.platform.digital.DigitalCarrierStore.*;

import com.tmsone.platform.digital.DigitalAccess.Scope;
import com.tmsone.platform.digital.DigitalCarrierInputs.Capacity;
import com.tmsone.platform.digital.DigitalCarrierInputs.Profile;
import com.tmsone.platform.digital.DigitalCarrierInputs.ProfileAction;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DigitalCarrierProfiles {
    private final DigitalCarrierStore store;
    private final DigitalEvents events;
    DigitalCarrierProfiles(DigitalCarrierStore store, DigitalEvents events) {
        this.store = store;
        this.events = events;
    }

    @Transactional
    public Map<String,Object> register(Scope scope,Profile input) {
        return save(scope,null,input);
    }

    @Transactional
    Map<String,Object> save(Scope scope, UUID profileId, Profile input) {
        store.lock(scope);
        String code = input.code().strip().toUpperCase(Locale.ROOT);
        String name = input.name().strip().replaceAll("\\s+", " ");
        try {
            if (profileId == null) {
                profileId = store.insert(scope, """
                    INSERT INTO digital_carriers(tenant_id,branch_id,code,name,contact_name,email,phone,service_regions,
                        services,trade_licence,licence_expires_on,insurance_reference,insurance_expires_on,document_reference,notes)
                    VALUES(:tenant,:branch,:code,:name,:contact,:email,:phone,:regions,:services,:licence,:licenceDate,
                        :insurance,:insuranceDate,:document,:notes) RETURNING id
                    """, profileFields(profileId, code, name, input));
                events.record(scope,"digital.carrier.created","digital_carrier",profileId);
            } else {
                Map<String,Object> existing = store.profile(scope,profileId);
                if (!existing.get("code").equals(code)) throw invalid("A carrier code stays fixed after creation");
                if ("ACTIVE".equals(existing.get("status"))) {
                    requireCompliance(scope,input.tradeLicence(),input.licenceExpiresOn(),input.insuranceReference(),input.insuranceExpiresOn());
                }
                store.update(scope, """
                    UPDATE digital_carriers SET name=:name,contact_name=:contact,email=:email,phone=:phone,service_regions=:regions,
                        services=:services,trade_licence=:licence,licence_expires_on=:licenceDate,insurance_reference=:insurance,
                        insurance_expires_on=:insuranceDate,document_reference=:document,notes=:notes,updated_at=now()
                    WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                    """, profileFields(profileId, code, name, input));
                events.record(scope,"digital.carrier.updated","digital_carrier",profileId);
            }
            if (input.operatingProfile()!=null) {
                var operating=input.operatingProfile();
                store.update(scope,"""
                    UPDATE digital_carriers SET payment_terms_days=:terms,equipment_capabilities=string_to_array(:equipment,','),
                        handles_dangerous_goods=:dangerous,cross_border=:border,temperature_monitoring=:temperature
                    WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                    ""","id",profileId,"terms",operating.paymentTermsDays(),
                    "equipment",String.join(",",operating.equipmentCapabilities().stream().distinct().toList()),
                    "dangerous",operating.handlesDangerousGoods(),"border",operating.crossBorder(),"temperature",operating.temperatureMonitoring());
            }
        } catch (DuplicateKeyException duplicate) {
            throw conflict("A carrier with this code or name already exists in the branch");
        }
        return store.profile(scope,profileId);
    }

    @Transactional
    Map<String,Object> status(Scope scope, UUID profileId, ProfileAction input) {
        store.lock(scope);
        var profile=store.profile(scope,profileId);
        String next = switch (input.action()) {
            case "APPROVE" -> {
                if (!"ONBOARDING".equals(profile.get("status"))) throw conflict("This carrier is outside onboarding");
                requireCompliance(scope,(String)profile.get("tradeLicence"),(LocalDate)profile.get("licenceExpiresOn"),
                    (String)profile.get("insuranceReference"),(LocalDate)profile.get("insuranceExpiresOn"));
                yield "ACTIVE";
            }
            case "SUSPEND" -> {
                if (!"ACTIVE".equals(profile.get("status"))) throw conflict("Only active carriers can be suspended");
                if (clean(input.notes()) == null) throw invalid("Enter a reason for suspension");
                yield "SUSPENDED";
            }
            default -> {
                if (!"SUSPENDED".equals(profile.get("status"))) throw conflict("Only suspended carriers can reopen onboarding");
                yield "ONBOARDING";
            }
        };
        store.update(scope, """
            UPDATE digital_carriers SET status=:status,notes=coalesce(:reason,notes),updated_at=now()
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            ""","id",profileId,"status",next,"reason",clean(input.notes()));
        events.record(scope,"digital.carrier."+input.action().toLowerCase(Locale.ROOT),"digital_carrier",profileId);
        return store.profile(scope,profileId);
    }

    @Transactional
    Map<String,Object> saveCapacity(Scope scope, UUID id, Capacity input) {
        store.lock(scope);
        UUID carrier = carrierFor(scope,input.carrierId());
        requireEligibleEquipment(scope,carrier,input.equipment(),true);
        if (!input.availableUntil().isAfter(input.availableFrom()) || !input.availableUntil().isAfter(now(scope))) {
            throw invalid("Choose a valid capacity window with an end time in the future");
        }
        var previous = id == null ? Map.<String,Object>of() : store.capacity(scope,id);
        if (id != null) {
            if (!carrier.equals(previous.get("carrierId"))) throw invalid("A capacity offer stays with its original carrier");
            requireEditableCapacity(scope,id,previous);
        }
        var origin = capacityEndpoint(scope,input.originLocationId(),input.origin(),
            (UUID)previous.get("originLocationId"),(String)previous.get("origin"));
        var destination = capacityEndpoint(scope,input.destinationLocationId(),input.destination(),
            (UUID)previous.get("destinationLocationId"),(String)previous.get("destination"));
        if (DigitalCarrierRoute.matches(origin.id(),origin.name(),destination.id(),destination.name()))
            throw invalid("Enter different lane endpoints");
        if (clean(input.vehicleReference()) != null && input.units() != 1) throw invalid("A specific vehicle reference uses one available unit");
        Object[] fields=capacityFields(id,carrier,input,origin,destination);
        if (id == null) {
            id=store.insert(scope, """
                INSERT INTO digital_carrier_capacity(tenant_id,branch_id,carrier_id,origin,destination,
                    origin_location_id,destination_location_id,equipment,available_from,
                    available_until,units,payload_tonnes,vehicle_reference,notes)
                VALUES(:tenant,:branch,:carrier,:origin,:destination,:originId,:destinationId,:equipment,:from,:until,:units,:payload,:vehicle,:notes)
                RETURNING id
                """,fields);
            events.record(scope,"digital.carrier.capacity_created","digital_carrier_capacity",id);
        } else {
            store.update(scope, """
                UPDATE digital_carrier_capacity SET origin=:origin,destination=:destination,origin_location_id=:originId,
                    destination_location_id=:destinationId,equipment=:equipment,available_from=:from,
                    available_until=:until,units=:units,payload_tonnes=:payload,vehicle_reference=:vehicle,notes=:notes,updated_at=now()
                WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                """,fields);
            events.record(scope,"digital.carrier.capacity_updated","digital_carrier_capacity",id);
        }
        return store.capacity(scope,id);
    }

    @Transactional
    Map<String,Object> closeCapacity(Scope scope, UUID id) {
        store.lock(scope);
        var previous=store.capacity(scope,id);
        requireEditableCapacity(scope,id,previous);
        store.update(scope, """
            UPDATE digital_carrier_capacity SET status='CLOSED',updated_at=now() WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            ""","id",id);
        events.record(scope,"digital.carrier.capacity_closed","digital_carrier_capacity",id);
        return store.capacity(scope,id);
    }

    void requireEligible(Scope scope, UUID carrier) {
        requireEligibleEquipment(scope,carrier,null,false);
    }

    void requireEligibleEquipment(Scope scope,UUID carrier,String equipment,boolean concreteOffer) {
        var profile=store.profile(scope,carrier);
        if (!Boolean.TRUE.equals(profile.get("eligible"))) {
            throw conflict("Carrier must be active with valid trade licence and insurance");
        }
        if (equipment!=null && profile.get("equipmentCapabilities") instanceof java.util.List<?> capabilities
                && !capabilities.isEmpty() && (concreteOffer||!"ANY".equals(equipment)) && !capabilities.contains(equipment)) {
            throw invalid("Choose equipment covered by the carrier's registered capabilities");
        }
    }

    static UUID carrierFor(Scope scope, UUID carrier) {
        if (scope.internal()) {
            if (carrier == null) throw invalid("Select a carrier");
            return carrier;
        }
        if (carrier != null && !carrier.equals(scope.subjectId())) throw DigitalAccess.forbidden("Select your own carrier account");
        return scope.subjectId();
    }

    private void requireEditableCapacity(Scope scope, UUID id, Map<String,Object> previous) {
        if (!"OPEN".equals(previous.get("status"))) throw conflict("This offer is closed");
        if (!store.rows(scope, """
            SELECT 1 AS linked FROM digital_carrier_awards a
            JOIN digital_tender_responses r ON (r.tenant_id,r.branch_id,r.id)=(a.tenant_id,a.branch_id,a.response_id)
            JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(a.tenant_id,a.branch_id,a.trip_id)
            WHERE a.tenant_id=:tenant AND a.branch_id=:branch AND a.status='AWARDED' AND r.capacity_id=:id
                AND t.status NOT IN ('CANCELLED','CLOSED') LIMIT 1
            ""","id",id).isEmpty()) {
            throw conflict("This offer supports an active award. Review that award before changing capacity");
        }
    }

    private static void requireCompliance(Scope scope,String licence,LocalDate licenceDate,String insurance,LocalDate insuranceDate) {
        if (clean(licence)==null || clean(insurance)==null || licenceDate==null || insuranceDate==null
            || licenceDate.isBefore(today(scope)) || insuranceDate.isBefore(today(scope))) {
            throw invalid("Enter a valid trade licence and insurance reference with current expiry dates");
        }
    }

    private static Object[] profileFields(UUID id,String code,String name,Profile input) {
        return new Object[]{"id",id,"code",code,"name",name,"contact",input.contactName().strip(),"email",input.email().strip(),
            "phone",clean(input.phone()),"regions",input.serviceRegions().strip(),"services",clean(input.services()),
            "licence",clean(input.tradeLicence()),"licenceDate",input.licenceExpiresOn(),"insurance",clean(input.insuranceReference()),
            "insuranceDate",input.insuranceExpiresOn(),"document",clean(input.documentReference()),"notes",clean(input.notes())};
    }

    private Endpoint capacityEndpoint(Scope scope,UUID locationId,String text,UUID previousId,String previousName) {
        if (locationId != null) {
            if (locationId.equals(previousId)) return new Endpoint(previousId,previousName);
            var location=store.capacityLocation(scope,locationId);
            return new Endpoint(locationId,(String)location.get("name"));
        }
        String name=clean(text);
        if (name==null) throw invalid("Enter both lane endpoints or choose saved locations");
        if (previousId!=null && name.equals(previousName)) return new Endpoint(previousId,previousName);
        return new Endpoint(null,name);
    }

    private static Object[] capacityFields(UUID id,UUID carrier,Capacity input,Endpoint origin,Endpoint destination) {
        return new Object[]{"id",id,"carrier",carrier,"origin",origin.name(),"destination",destination.name(),
            "originId",origin.id(),"destinationId",destination.id(),
            "equipment",input.equipment(),"from",input.availableFrom(),"until",input.availableUntil(),"units",input.units(),
            "payload",input.payloadTonnes(),"vehicle",clean(input.vehicleReference()),"notes",clean(input.notes())};
    }

    private record Endpoint(UUID id,String name) { }
}
