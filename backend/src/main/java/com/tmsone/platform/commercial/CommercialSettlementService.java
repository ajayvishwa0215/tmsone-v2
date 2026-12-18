package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialBillingStore.*;

import com.tmsone.platform.settings.OperatingSettings;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
class CommercialSettlementService {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SETTLEMENT_SELECT = """
        SELECT s.id,s.reference,s.trip_id,t.reference AS trip_reference,s.vehicle_id,v.code AS vehicle_code,
               s.driver_id,s.carrier_id,s.payee_type,s.payee_name,s.status,s.currency,s.service_on,s.pay_basis,s.units,s.unit_rate,
               s.base_amount,s.allowances,s.deductions,s.net_amount,s.source_reference,s.notes,s.created_at,s.approved_at,
               s.settled_at,s.payment_reference,s.export_reference,s.exported_at,s.settlement_cycle,
               s.driver_split_basis,s.carrier_recovery_id,s.carrier_terms_days,
               s.main_leg_order_id,s.main_leg_invoice_id,m.mode AS main_leg_mode,o.reference AS shipment_reference,m.booking_reference,
               coalesce(s.payment_due_on,s.service_on) AS payment_due_on
        FROM commercial_settlements s
        LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(s.tenant_id,s.branch_id,s.trip_id)
        LEFT JOIN transport_multimodal_shipments m ON (m.tenant_id,m.branch_id,m.order_id)=(s.tenant_id,s.branch_id,s.main_leg_order_id)
        LEFT JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.id)=(s.tenant_id,s.branch_id,s.main_leg_order_id)
        LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(s.tenant_id,s.branch_id,s.vehicle_id)
        WHERE s.tenant_id=:tenant AND s.branch_id=:branch
        """;
    private static final String TRIPS = """
        SELECT t.id,t.reference,t.vehicle_id,v.code AS vehicle_code,t.driver_id,d.name AS driver_name,d.pay_basis AS driver_basis,
               d.pay_rate AS driver_rate,t.helper_id,h.name AS helper_name,h.pay_basis AS helper_basis,h.pay_rate AS helper_rate,
               t.estimated_driver_pay,r.distance_km,r.duration_minutes,
               a.carrier_id AS awarded_carrier_id,c.name AS awarded_carrier_name,a.amount AS awarded_carrier_rate,
               coalesce(p.service_on,cast(t.planned_dispatch_at as date),cast(t.updated_at AT TIME ZONE b.timezone as date)) AS service_on
        FROM transport_trips t
        JOIN branches b ON (b.tenant_id,b.id)=(t.tenant_id,t.branch_id)
        LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
        LEFT JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id)=(t.tenant_id,t.branch_id,t.driver_id)
        LEFT JOIN transport_resources h ON (h.tenant_id,h.branch_id,h.id)=(t.tenant_id,t.branch_id,t.helper_id)
        LEFT JOIN transport_routes r ON (r.tenant_id,r.branch_id,r.trip_id)=(t.tenant_id,t.branch_id,t.id)
        LEFT JOIN digital_carrier_awards a ON (a.tenant_id,a.branch_id,a.trip_id)=(t.tenant_id,t.branch_id,t.id) AND a.status='AWARDED'
        LEFT JOIN digital_carriers c ON (c.tenant_id,c.branch_id,c.id)=(a.tenant_id,a.branch_id,a.carrier_id)
        LEFT JOIN LATERAL (SELECT cast(max(delivered_at) as date) AS service_on FROM transport_pods p
                           WHERE (p.tenant_id,p.branch_id,p.trip_id)=(t.tenant_id,t.branch_id,t.id)) p ON true
        WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.status IN ('DELIVERED','CLOSED')
        """;
    private static final String RECOVERIES = """
        SELECT r.id,a.carrier_id,c.name AS carrier_name,r.old_vehicle_id,v.code AS vehicle_code,r.carrier_payable,
            r.release_reference,r.financial_note,r.decided_at,
            EXISTS (SELECT 1 FROM commercial_settlements s WHERE (s.tenant_id,s.branch_id,s.trip_id)=(r.tenant_id,r.branch_id,r.trip_id)
                AND s.payee_type='CARRIER' AND s.status<>'VOID'
                AND (s.carrier_id=a.carrier_id OR lower(s.payee_name)=lower(c.name))) AS reserved
        FROM transport_carrier_recoveries r
        JOIN digital_carrier_awards a ON (a.tenant_id,a.branch_id,a.id,a.trip_id)=(r.tenant_id,r.branch_id,r.award_id,r.trip_id)
        JOIN digital_carriers c ON (c.tenant_id,c.branch_id,c.id)=(a.tenant_id,a.branch_id,a.carrier_id)
        LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(r.tenant_id,r.branch_id,r.old_vehicle_id)
        WHERE r.tenant_id=:tenant AND r.branch_id=:branch AND r.trip_id=:trip AND r.status='APPROVED' AND a.status='REVOKED'
            AND r.carrier_payable>0 AND r.currency=:currency
        """;

    private final CommercialBillingStore store;
    private final OperatingSettings operating;
    private final CommercialDriverPayouts drivers;
    private final MainLegCarrierSettlement mainLegSettlements;

    CommercialSettlementService(CommercialBillingStore store, OperatingSettings operating, CommercialDriverPayouts drivers,
                                MainLegCarrierSettlement mainLegSettlements) {
        this.store = store;
        this.operating = operating;
        this.drivers = drivers;
        this.mainLegSettlements = mainLegSettlements;
    }

    Map<String, Object> workspace(Scope scope) {
        return Map.of("currency", scope.currency(), "businessDate", scope.today(),
            "settlements", store.rows(scope, SETTLEMENT_SELECT + " ORDER BY s.created_at DESC LIMIT 500"),
            "trips", store.rows(scope, TRIPS + " ORDER BY service_on DESC,t.reference LIMIT 500"),
            "carriers", store.rows(scope, """
                SELECT id,code,name FROM digital_carriers WHERE tenant_id=:tenant AND branch_id=:branch AND status='ACTIVE'
                ORDER BY name,code
                """),
            "carrierNames", store.rows(scope, """
                SELECT name FROM digital_carriers WHERE tenant_id=:tenant AND branch_id=:branch AND status='ACTIVE'
                UNION SELECT payee_name AS name FROM commercial_settlements
                WHERE tenant_id=:tenant AND branch_id=:branch AND payee_type='CARRIER' ORDER BY name
                """));
    }

    Map<String, Object> details(Scope scope, UUID id) {
        var settlement = store.one(scope, "Settlement", SETTLEMENT_SELECT + " AND s.id=:id", "id", id);
        var detail = new LinkedHashMap<String,Object>(Map.of("settlement", settlement,
            "assignmentEvidence",drivers.evidence(scope,id),
            "events", store.rows(scope, """
                SELECT e.action,e.notes,e.occurred_at,u.display_name AS actor
                FROM commercial_settlement_events e JOIN app_users u ON u.id=e.actor_id
                WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.settlement_id=:id ORDER BY e.occurred_at DESC,e.id
                """, "id", id)));
        if ("CARRIER".equals(settlement.get("payeeType"))) {
            var linked = store.rows(scope,"""
                SELECT carrier_audit::text AS audit FROM document_intake
                WHERE (tenant_id,branch_id)=(:tenant,:branch) AND kind='CARRIER_INVOICE' AND result_id=:id
                    AND carrier_audit IS NOT NULL ORDER BY updated_at DESC LIMIT 1
                ""","id",id);
            if (!linked.isEmpty()) detail.put("carrierInvoiceAudit",JSON.readTree((String)linked.getFirst().get("audit")));
        }
        return detail;
    }

    Map<String,Object> payees(Scope scope, UUID trip) {
        var ready = store.one(scope,"Delivered trip",TRIPS + " AND t.id=:id","id",trip);
        var crew = drivers.crew(scope,trip);
        return Map.of("splitRequired",crew.splitRequired(),"drivers",crew.drivers(),
            "recoveryRequired",ready.get("awardedCarrierId") == null && hasApprovedRecovery(scope,trip),
            "recoveries",store.rows(scope,RECOVERIES + " ORDER BY r.decided_at,r.id","trip",trip,"currency",scope.currency()));
    }

    @Transactional
    public Map<String, Object> create(Scope scope, CommercialBillingInputs.Settlement request) {
        var trip = store.one(scope, "Delivered trip", TRIPS + " AND t.id=:id FOR UPDATE OF t", "id", request.tripId());
        boolean driver = "DRIVER".equals(request.payeeType());
        UUID driverId = request.driverId();
        UUID carrierId = driver ? null : (UUID) trip.get("awardedCarrierId");
        UUID costVehicle = (UUID) trip.get("vehicleId");
        UUID recoveryId = request.carrierRecoveryId();
        String splitBasis = null;
        String assignmentEvidence = null;
        String payee;
        if (driver) {
            if (recoveryId != null || request.carrierId() != null) throw invalid("Carrier details do not apply to a driver payout");
            var booking = drivers.book(drivers.crew(scope,request.tripId()),request);
            payee = booking.payeeName();
            costVehicle = booking.vehicleId();
            splitBasis = booking.splitBasis();
            assignmentEvidence = booking.evidence();
        } else {
            if (driverId != null || request.driverSplitBasis() != null || request.costVehicleId() != null) {
                throw invalid("Driver assignment and split information applies only to driver payouts");
            }
            payee = clean(request.payeeName());
            if (recoveryId != null) {
                var recovery = recoverable(scope,request,recoveryId);
                carrierId = (UUID) recovery.get("carrierId");
                costVehicle = (UUID) recovery.get("oldVehicleId");
                payee = (String) recovery.get("carrierName");
            } else if (carrierId != null) {
                String awardedName = (String) trip.get("awardedCarrierName");
                if (payee != null && !payee.equalsIgnoreCase(awardedName)) throw invalid("Use the carrier awarded to this trip");
                payee = awardedName;
            } else if (hasApprovedRecovery(scope,request.tripId())) {
                throw invalid("Select an authorized prior carrier payable for this recovered trip");
            }
            if (request.carrierId()!=null) {
                if (carrierId!=null && !request.carrierId().equals(carrierId))
                    throw invalid("Use the carrier on the trip award or authorized recovery");
                if (carrierId==null) {
                    var selected=store.rows(scope,"""
                        SELECT id,name FROM digital_carriers WHERE tenant_id=:tenant AND branch_id=:branch
                            AND id=:id AND status='ACTIVE' FOR SHARE
                        ""","id",request.carrierId());
                    if (selected.isEmpty()) throw invalid("Select an active carrier in this branch");
                    carrierId=request.carrierId();
                    payee=(String)selected.getFirst().get("name");
                }
            }
            if (payee == null) throw invalid("Enter the carrier or subcontractor name");
            payee = payee.replaceAll("\\s+", " ");
            if (carrierId==null) {
                var matches=store.rows(scope,"""
                    SELECT id,name FROM digital_carriers WHERE tenant_id=:tenant AND branch_id=:branch
                        AND lower(name)=lower(:name) AND status='ACTIVE'
                    ""","name",payee);
                if (!matches.isEmpty()) {
                    carrierId=(UUID)matches.getFirst().get("id");
                    payee=(String)matches.getFirst().get("name");
                }
            }
            if (List.of("SALARY", "HOURLY").contains(request.payBasis())) throw invalid("Select a carrier settlement basis");
            if (clean(request.sourceReference()) == null) throw invalid("Enter a carrier invoice or service reference");
            MainLegCarrierSettlement.rejectDuplicateInvoice(store, scope, carrierId, payee, clean(request.sourceReference()), false);
        }
        if (List.of("PER_TRIP", "FIXED", "SALARY").contains(request.payBasis())
                && request.units().compareTo(BigDecimal.ONE) != 0) {
            throw invalid("Trip, fixed and apportioned salary amounts use one unit");
        }
        BigDecimal base = money(request.units().multiply(request.unitRate()));
        BigDecimal net = base.add(request.allowances()).subtract(request.deductions());
        if (base.precision() > 17 || net.precision() > 17) throw invalid("The settlement exceeds the total amount limit");
        if (net.signum() < 0) throw invalid("Deductions exceed the gross settlement");
        LocalDate service = (LocalDate) trip.get("serviceOn");
        if (service.isAfter(scope.today())) throw conflict("The selected trip has a future service date");
        String cycle = operating.defaults(scope.tenant(),scope.branch()).settlementCycle();
        Number carrierTerms=carrierId==null?null:(Number)store.one(scope,"Carrier","""
            SELECT payment_terms_days FROM digital_carriers WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            ""","id",carrierId).get("paymentTermsDays");
        LocalDate paymentDue = carrierTerms==null?OperatingSettings.settlementDueOn(service,cycle):service.plusDays(carrierTerms.intValue());
        UUID id;
        try {
            id = store.insert(scope, """
                INSERT INTO commercial_settlements(tenant_id,branch_id,trip_id,vehicle_id,driver_id,carrier_id,payee_type,payee_name,currency,
                    service_on,pay_basis,units,unit_rate,base_amount,allowances,deductions,net_amount,source_reference,notes,created_by,
                    settlement_cycle,payment_due_on,driver_split_basis,driver_assignment_evidence,carrier_recovery_id,carrier_terms_days)
                VALUES (:tenant,:branch,:trip,:vehicle,:driver,:carrier,:type,:payee,:currency,:service,:basis,:units,:rate,:base,:allowances,
                    :deductions,:net,:source,:note,:actor,:cycle,:paymentDue,:split,cast(:evidence as jsonb),:recovery,:terms) RETURNING id
                """, "trip", request.tripId(), "vehicle", costVehicle, "driver", driverId, "carrier", carrierId,
                "type", request.payeeType(), "payee", payee, "currency", scope.currency(), "service", service,
                "basis", request.payBasis(), "units", request.units(), "rate", request.unitRate(), "base", base,
                "allowances", request.allowances(), "deductions", request.deductions(), "net", net,
                "source", clean(request.sourceReference()), "note", clean(request.notes()),"cycle",cycle,"paymentDue",paymentDue,
                "split",splitBasis,"evidence",assignmentEvidence,"recovery",recoveryId,"terms",carrierTerms);
        } catch (DuplicateKeyException duplicate) {
            throw conflict("This trip already has an active settlement for the selected payee");
        }
        String createdNote = recoveryId == null ? (splitBasis == null ? null : "Driver split · " + request.sourceReference().strip())
            : "Authorized carrier recovery · " + request.sourceReference().strip();
        store.settlementEvent(scope, id, "CREATED", createdNote);
        return details(scope, id);
    }

    private boolean hasApprovedRecovery(Scope scope, UUID trip) {
        return Boolean.TRUE.equals(store.one(scope,"Carrier recovery status","""
            SELECT EXISTS (SELECT 1 FROM transport_carrier_recoveries
                WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip AND status='APPROVED') AS recovered
            ""","trip",trip).get("recovered"));
    }

    private Map<String,Object> recoverable(Scope scope, CommercialBillingInputs.Settlement request, UUID id) {
        var recovery = store.one(scope,"Authorized carrier recovery",RECOVERIES + " AND r.id=:id",
            "trip",request.tripId(),"currency",scope.currency(),"id",id);
        if (Boolean.TRUE.equals(recovery.get("reserved"))) throw conflict("This carrier already has an active settlement on the trip");
        if (!"FIXED".equals(request.payBasis()) || request.units().compareTo(BigDecimal.ONE)!=0
                || request.unitRate().compareTo(decimal(recovery,"carrierPayable"))!=0
                || request.allowances().signum()!=0 || request.deductions().signum()!=0) {
            throw invalid("Use the approved carrier recovery amount as one fixed payment without additional adjustments");
        }
        return recovery;
    }

    @Transactional
    public Map<String, Object> action(Scope scope, UUID id, CommercialBillingInputs.SettlementAction request) {
        var settlement = store.one(scope, "Settlement", """
            SELECT status,export_reference,created_by,net_amount,payee_type,trip_id,driver_split_basis,
                main_leg_order_id,currency,source_reference FROM commercial_settlements
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id FOR UPDATE
            """, "id", id);
        String status = (String) settlement.get("status");
        String note = clean(request.notes());
        String reference = clean(request.reference());
        switch (request.action()) {
            case "APPROVE" -> {
                requireStatus(status, "DRAFT", "Only draft settlements can be approved");
                requireMainLegCost(scope, settlement);
                if ("DRIVER".equals(settlement.get("payeeType"))) {
                    if (settlement.get("driverSplitBasis") == null && drivers.changedPrimary(scope,(UUID) settlement.get("tripId"))) {
                        throw conflict("Void this earlier whole-trip draft and create an evidenced split for the reassigned driver");
                    }
                    if (settlement.get("driverSplitBasis") != null && note == null) {
                        throw invalid("Record how you verified this driver's share before approval");
                    }
                }
                operating.validateApproval(scope.tenant(),scope.branch(),(UUID) settlement.get("createdBy"),scope.actor(),decimal(settlement,"netAmount"));
                change(scope, id, "APPROVED");
            }
            case "REOPEN" -> {
                requireStatus(status, "APPROVED", "Only an approved, unpaid settlement can be reopened");
                requireUnlinked(settlement);
                change(scope, id, "DRAFT");
            }
            case "SETTLE" -> {
                requireStatus(status, "APPROVED", "Only approved settlements can be paid");
                requireMainLegCost(scope, settlement);
                if (reference == null) throw invalid("Enter a payment reference from the external payment process");
                store.update(scope, """
                    UPDATE commercial_settlements SET status='SETTLED',settled_at=now(),payment_reference=:payment
                    WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                    """, "id", id, "payment", reference);
                note = noteWithReference(reference, note);
            }
            case "VOID" -> {
                if (!List.of("DRAFT", "APPROVED").contains(status)) throw conflict("Void is available before payment");
                requireUnlinked(settlement);
                if (note == null) throw invalid("Enter the reason for voiding this settlement");
                change(scope, id, "VOID");
            }
            case "LINK_EXPORT" -> {
                if (!List.of("APPROVED", "SETTLED").contains(status)) throw conflict("Approve the settlement before recording accounting handoff");
                if (reference == null) throw invalid("Enter a handoff reference");
                if (settlement.get("exportReference") != null) throw conflict("This settlement already has an accounting handoff reference");
                store.update(scope, """
                    UPDATE commercial_settlements SET export_reference=:external,exported_at=now()
                    WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                    """, "id", id, "external", reference);
                note = noteWithReference(reference, note);
            }
            default -> throw invalid("Unknown settlement action");
        }
        store.settlementEvent(scope, id, request.action(), note);
        return details(scope, id);
    }

    private void requireMainLegCost(Scope scope, Map<String,Object> settlement) {
        if (settlement.get("mainLegOrderId") instanceof UUID orderId) {
            mainLegSettlements.requireRecordedActual(scope, orderId, (String) settlement.get("currency"),
                decimal(settlement,"netAmount"), (String) settlement.get("sourceReference"));
        }
    }

    private void change(Scope scope, UUID id, String status) {
        store.update(scope, """
            UPDATE commercial_settlements SET status=:next,approved_at=CASE WHEN cast(:next as text)='APPROVED' THEN now() ELSE NULL END
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "next", status, "id", id);
    }

    private static void requireStatus(String status, String expected, String message) {
        if (!expected.equals(status)) throw conflict(message);
    }

    private static void requireUnlinked(Map<String, Object> settlement) {
        if (settlement.get("exportReference") != null) throw conflict("The settlement already has an accounting handoff reference");
    }

    private static String noteWithReference(String reference, String note) {
        if (note == null) return reference;
        String combined = reference + " · " + note;
        return combined.length() > 1000 ? combined.substring(0, 1000) : combined;
    }
}
