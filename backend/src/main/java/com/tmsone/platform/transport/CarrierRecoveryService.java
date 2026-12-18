package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportCatalog.*;
import static com.tmsone.platform.transport.TransportInputs.*;
import static com.tmsone.platform.transport.TransportStore.*;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class CarrierRecoveryService {
    private static final String RECOVERIES = """
        SELECT c.id,c.trip_id,c.award_id,c.request_key,c.old_vehicle_id,c.old_driver_id,c.vehicle_id,c.driver_id,
               c.handoff_location,c.release_reference,c.reason,c.carrier_payable,c.currency,c.financial_note,
               c.status,c.created_by,c.created_at,c.decided_by,c.decided_at,c.decision_note,
               a.amount AS award_amount,a.status AS award_status,p.name AS carrier_name,n.reference AS tender_reference,
               v.code || ' · ' || v.name AS vehicle,d.name AS driver,m.display_name AS submitted_by,j.display_name AS reviewer
        FROM transport_carrier_recoveries c
        JOIN digital_carrier_awards a ON (a.tenant_id,a.branch_id,a.id)=(c.tenant_id,c.branch_id,c.award_id)
        JOIN digital_carrier_tenders n ON (n.tenant_id,n.branch_id,n.id)=(a.tenant_id,a.branch_id,a.tender_id)
        JOIN digital_carriers p ON (p.tenant_id,p.branch_id,p.id)=(a.tenant_id,a.branch_id,a.carrier_id)
        JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(c.tenant_id,c.branch_id,c.vehicle_id)
        JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id)=(c.tenant_id,c.branch_id,c.driver_id)
        JOIN app_users m ON m.id=c.created_by
        LEFT JOIN app_users j ON j.id=c.decided_by
        WHERE c.tenant_id=? AND c.branch_id=? AND c.trip_id=?
        """;

    private final JdbcTemplate jdbc;
    private final TransportStore store;
    private final TransportCatalog catalog;
    private final TransportService transport;
    private final TenantAccess access;

    CarrierRecoveryService(JdbcTemplate jdbc, TransportStore store, TransportCatalog catalog,
            TransportService transport, TenantAccess access) {
        this.jdbc = jdbc;
        this.store = store;
        this.catalog = catalog;
        this.transport = transport;
        this.access = access;
    }

    List<Map<String, Object>> history(CurrentUser actor, TransportScope scope, UUID tripId) {
        store.tripHeader(scope, tripId);
        var grants = access.grantsFor(actor, scope.tenantId()).permissionKeys();
        var recoveries = store.rows(scope, RECOVERIES + " ORDER BY c.created_at DESC,c.id", tripId);
        for (var row : recoveries) {
            boolean pending = "PENDING".equals(row.get("status"));
            boolean owner = scope.userId().equals(uuid(row, "createdBy"));
            boolean reviewer = pending && !owner && grants.contains("digital.approve");
            row.put("mayApprove", reviewer && (amount(row, "carrierPayable").signum() == 0 || grants.contains("finance.approve")));
            row.put("mayReject", reviewer);
            row.put("mayWithdraw", pending && owner);
        }
        return recoveries;
    }

    @Transactional
    public Map<String, Object> request(TransportScope scope, UUID tripId, CarrierRecoveryInput input) {
        store.lockBranch(scope);
        var trip = store.tripHeader(scope, tripId);
        var existing = store.first(scope, RECOVERIES + " AND c.request_key=?", tripId, input.requestKey());
        if (existing != null) {
            if (!sameRequest(scope, existing, input)) throw conflict("This recovery request key was used with different details");
            return existing;
        }
        if (store.first(scope, RECOVERIES + " AND c.status='PENDING'", tripId) != null) {
            throw conflict("Review or withdraw the pending recovery for this trip first");
        }
        var assignment = new ReassignInput(input.requestKey(), input.expectedVehicleId(), input.expectedDriverId(),
            input.vehicleId(), input.driverId(), input.reason(), input.safetyConfirmed());
        var award = requireCurrentAward(scope, tripId, trip, input.expectedAwardId());
        requireFleetTakeover(scope, trip, assignment);
        requirePayable(scope, tripId, award, input.carrierPayable());
        UUID id = jdbc.queryForObject("""
            INSERT INTO transport_carrier_recoveries (tenant_id,branch_id,trip_id,award_id,request_key,old_vehicle_id,
                old_driver_id,vehicle_id,driver_id,handoff_location,release_reference,reason,carrier_payable,currency,financial_note,created_by)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) RETURNING id
            """, UUID.class, scope.tenantId(), scope.branchId(), tripId, input.expectedAwardId(), input.requestKey(),
            input.expectedVehicleId(), input.expectedDriverId(), input.vehicleId(), input.driverId(), input.handoffLocation().strip(),
            input.releaseReference().strip(), input.reason().strip(), input.carrierPayable(), string(award, "currency"),
            input.financialNote().strip(), scope.userId());
        store.audit(scope, "carrier_recovery.requested", "transport_carrier_recovery", id);
        return read(scope, tripId, id);
    }

    @Transactional
    public Map<String, Object> decide(CurrentUser actor, TransportScope scope, UUID tripId, UUID recoveryId, CarrierRecoveryAction input) {
        store.lockBranch(scope);
        var recovery = read(scope, tripId, recoveryId);
        String outcome = switch (input.action()) {
            case "APPROVE" -> "APPROVED";
            case "REJECT" -> "REJECTED";
            case "WITHDRAW" -> "WITHDRAWN";
            default -> throw invalid("Choose a supported carrier recovery action");
        };
        if ("WITHDRAWN".equals(outcome)) {
            if (!scope.userId().equals(uuid(recovery, "createdBy"))) {
                throw forbidden("Only the requester can withdraw this recovery");
            }
        } else {
            access.requireBranchPermission(actor, scope.tenantId(), scope.branchId(), "digital.approve");
            if (scope.userId().equals(uuid(recovery, "createdBy"))) {
                throw forbidden("A different authorized user must review the recovery");
            }
        }
        String note = input.note().strip();
        if (!"PENDING".equals(recovery.get("status"))) {
            if (outcome.equals(recovery.get("status")) && scope.userId().equals(uuid(recovery, "decidedBy"))
                    && note.equals(recovery.get("decisionNote"))) {
                return recovery;
            }
            throw conflict("This recovery already has a recorded decision");
        }
        if ("APPROVED".equals(outcome)) approve(actor, scope, tripId, recovery);
        jdbc.update("""
            UPDATE transport_carrier_recoveries SET status=?,decided_by=?,decided_at=now(),decision_note=?
            WHERE tenant_id=? AND branch_id=? AND trip_id=? AND id=?
            """, outcome, scope.userId(), note, scope.tenantId(), scope.branchId(), tripId, recoveryId);
        store.audit(scope, "carrier_recovery." + outcome.toLowerCase(java.util.Locale.ROOT), "transport_carrier_recovery", recoveryId);
        return read(scope, tripId, recoveryId);
    }

    private void approve(CurrentUser actor, TransportScope scope, UUID tripId, Map<String, Object> recovery) {
        var trip = store.tripHeader(scope, tripId);
        UUID recoveryId = uuid(recovery, "id");
        UUID awardId = uuid(recovery, "awardId");
        BigDecimal payable = amount(recovery, "carrierPayable");
        if (payable.signum() > 0) access.requireBranchPermission(actor, scope.tenantId(), scope.branchId(), "finance.approve");
        var award = requireCurrentAward(scope, tripId, trip, awardId);
        var assignment = new ReassignInput(recoveryId, uuid(recovery, "oldVehicleId"), uuid(recovery, "oldDriverId"),
            uuid(recovery, "vehicleId"), uuid(recovery, "driverId"), string(recovery, "reason"), true);
        requireFleetTakeover(scope, trip, assignment);
        requirePayable(scope, tripId, award, payable);
        int revoked = jdbc.update("""
            UPDATE digital_carrier_awards SET status='REVOKED',revoked_at=now(),revoked_by=?,revocation_reason=?
            WHERE tenant_id=? AND branch_id=? AND id=? AND trip_id=? AND status='AWARDED'
            """, scope.userId(), string(recovery, "reason"), scope.tenantId(), scope.branchId(), awardId, tripId);
        UUID tenderId = uuid(award, "tenderId");
        int closed = jdbc.update("""
            UPDATE digital_carrier_tenders SET status='CLOSED',updated_at=now()
            WHERE tenant_id=? AND branch_id=? AND id=? AND trip_id=? AND status='AWARDED'
            """, scope.tenantId(), scope.branchId(), tenderId, tripId);
        if (revoked != 1 || closed != 1) throw conflict("The award or tender changed before the recovery could be applied");
        jdbc.update("""
            INSERT INTO digital_tender_activity(tenant_id,branch_id,tender_id,carrier_id,actor_id,action,note)
            VALUES (?,?,?,?,?,'RECOVERY_APPROVED',?)
            """, scope.tenantId(), scope.branchId(), tenderId, uuid(award, "carrierId"), scope.userId(),
            string(recovery, "releaseReference"));
        transport.applyReassignment(scope, tripId, assignment);
        store.event(scope, tripId, null, "CARRIER_RECOVERY_APPROVED", string(recovery, "handoffLocation"),
            store.localNow(scope), null);
    }

    private Map<String, Object> requireCurrentAward(TransportScope scope, UUID tripId, Map<String, Object> trip, UUID awardId) {
        if (!awardId.equals(uuid(trip, "carrierAwardId"))) throw conflict("The active carrier award changed. Refresh the trip");
        return store.require(scope, """
            SELECT a.amount,a.currency,a.tender_id,a.carrier_id,c.name AS carrier_name
            FROM digital_carrier_awards a
            JOIN digital_carrier_tenders t ON (t.tenant_id,t.branch_id,t.id,t.trip_id)=(a.tenant_id,a.branch_id,a.tender_id,a.trip_id)
            JOIN digital_carriers c ON (c.tenant_id,c.branch_id,c.id)=(a.tenant_id,a.branch_id,a.carrier_id)
            WHERE a.tenant_id=? AND a.branch_id=? AND a.trip_id=? AND a.id=? AND a.status='AWARDED' AND t.status='AWARDED'
            """, "Active carrier award", tripId, awardId);
    }

    private void requireFleetTakeover(TransportScope scope, Map<String, Object> trip, ReassignInput assignment) {
        var asset = catalog.resource(scope, assignment.vehicleId(), "VEHICLE");
        String ownership = string(asset, "ownership");
        if (!"OWNED".equals(ownership) && !"LEASED".equals(ownership)) {
            throw invalid("Choose an owned or leased vehicle for the fleet takeover");
        }
        transport.requireReassignment(scope, trip, assignment);
    }

    private void requirePayable(TransportScope scope, UUID tripId, Map<String, Object> award, BigDecimal payable) {
        if (payable.compareTo(amount(award, "amount")) > 0) {
            throw invalid("The authorized carrier payable cannot exceed the original award amount");
        }
        var accrued = store.rows(scope, """
            SELECT s.net_amount,s.currency FROM commercial_settlements s
            WHERE s.tenant_id=? AND s.branch_id=? AND s.trip_id=? AND s.status<>'VOID' AND s.payee_type='CARRIER'
              AND (s.carrier_id=? OR (s.carrier_id IS NULL AND lower(s.payee_name)=lower(?)))
            """, tripId, uuid(award, "carrierId"), string(award, "carrierName"));
        if (accrued.size() > 1 || (!accrued.isEmpty() && (payable.compareTo(amount(accrued.getFirst(), "netAmount")) != 0
                || !award.get("currency").equals(accrued.getFirst().get("currency"))))) {
            throw conflict("Reconcile the existing carrier settlement with the recovery payable before continuing");
        }
    }

    private boolean sameRequest(TransportScope scope, Map<String, Object> existing, CarrierRecoveryInput input) {
        return scope.userId().equals(uuid(existing, "createdBy")) && input.expectedAwardId().equals(uuid(existing, "awardId"))
            && input.expectedVehicleId().equals(uuid(existing, "oldVehicleId")) && input.expectedDriverId().equals(uuid(existing, "oldDriverId"))
            && input.vehicleId().equals(uuid(existing, "vehicleId")) && input.driverId().equals(uuid(existing, "driverId"))
            && input.handoffLocation().strip().equals(existing.get("handoffLocation"))
            && input.releaseReference().strip().equals(existing.get("releaseReference")) && input.reason().strip().equals(existing.get("reason"))
            && input.carrierPayable().compareTo(amount(existing, "carrierPayable")) == 0
            && input.financialNote().strip().equals(existing.get("financialNote"));
    }

    private Map<String, Object> read(TransportScope scope, UUID tripId, UUID recoveryId) {
        return store.require(scope, RECOVERIES + " AND c.id=?", "Carrier recovery", tripId, recoveryId);
    }

    private static ResponseStatusException forbidden(String message) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, message);
    }
}
