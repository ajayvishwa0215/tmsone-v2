package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportCatalog.conflict;
import static com.tmsone.platform.transport.TransportCatalog.invalid;
import static com.tmsone.platform.transport.TransportScheduleTypes.*;
import static com.tmsone.platform.transport.TransportStore.*;

import com.tmsone.platform.digital.ScheduledCarrierTender;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.settings.TenantFeatureFlags;
import com.tmsone.platform.settings.TenantFeatureFlags.Feature;
import com.tmsone.platform.transport.TransportInputs.StopInput;
import com.tmsone.platform.transport.TransportInputs.TripInput;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
class TransportScheduling {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcTemplate jdbc;
    private final TransportStore store;
    private final TransportPlanning planning;
    private final TransportSchedulePlanner planner;
    private final ScheduledCarrierTender tenders;
    private final TenantFeatureFlags features;

    TransportScheduling(JdbcTemplate jdbc, TransportStore store, TransportPlanning planning,
            TransportSchedulePlanner planner, ScheduledCarrierTender tenders,TenantFeatureFlags features) {
        this.jdbc=jdbc;
        this.store=store;
        this.planning=planning;
        this.planner=planner;
        this.tenders=tenders;
        this.features=features;
    }

    @Transactional
    public Proposal propose(TransportScope scope,CurrentUser user,Input input) {
        features.requireEnabled(scope.tenantId(),Feature.SCHEDULING);
        if (new HashSet<>(input.orderIds()).size()!=input.orderIds().size()) {
            throw invalid("Select each order only once");
        }
        if (input.mode()!=Mode.OWN_FLEET) {
            tenders.require(user,scope.tenantId(),scope.branchId());
            if (input.tenderLeadMinutes()==null || input.tenderBudget()==null) {
                throw invalid("Enter a carrier response lead time and budget");
            }
        }
        Plan plan=planner.plan(scope,input);
        return jdbc.queryForObject("""
            INSERT INTO transport_schedule_proposals(tenant_id,branch_id,inputs,plan,created_by)
            VALUES (?,?,cast(? AS jsonb),cast(? AS jsonb),?)
            RETURNING id,expires_at
            """,(row,index)->new Proposal(row.getObject("id",UUID.class),row.getObject("expires_at",OffsetDateTime.class).toString(),plan),
            scope.tenantId(),scope.branchId(),JSON.writeValueAsString(input),JSON.writeValueAsString(plan),scope.userId());
    }

    @Transactional
    public Receipt apply(TransportScope scope,CurrentUser user,UUID id) {
        features.requireEnabled(scope.tenantId(),Feature.SCHEDULING);
        store.lockBranch(scope);
        var proposal=store.require(scope,"""
            SELECT inputs::text, plan::text, receipt::text, clock_timestamp()>=expires_at AS expired
            FROM transport_schedule_proposals WHERE tenant_id=? AND branch_id=? AND id=? AND created_by=?
            ""","Schedule proposal",id,scope.userId());
        Input input=JSON.readValue(string(proposal,"inputs"),Input.class);
        if (input.mode()!=Mode.OWN_FLEET) tenders.require(user,scope.tenantId(),scope.branchId());
        if (proposal.get("receipt")!=null) return JSON.readValue(string(proposal,"receipt"),Receipt.class);
        if (Boolean.TRUE.equals(proposal.get("expired"))) throw conflict("The proposal expired. Generate a new schedule");
        Plan reviewed=JSON.readValue(string(proposal,"plan"),Plan.class);
        Plan current=planner.plan(scope,input);
        if (!reviewed.equals(current)) throw conflict("Orders or resources changed. Generate and review a new schedule");
        if (current.lines().stream().allMatch(line->line.allocation()==Allocation.UNASSIGNED)) {
            throw invalid("No proposed assignments can be applied");
        }
        List<AppliedLine> created=new ArrayList<>();
        for (Line line : current.lines()) {
            if (line.allocation()!=Allocation.UNASSIGNED) created.add(applyLine(scope,user,id,line,input.tenderBudget()));
        }
        var receipt=new Receipt(created);
        jdbc.update("""
            UPDATE transport_schedule_proposals SET receipt=cast(? AS jsonb),applied_at=now(),applied_by=?
            WHERE tenant_id=? AND branch_id=? AND id=?
            """,JSON.writeValueAsString(receipt),scope.userId(),scope.tenantId(),scope.branchId(),id);
        store.audit(scope,"schedule.applied","transport_schedule_proposal",id);
        return receipt;
    }

    private AppliedLine applyLine(TransportScope scope,CurrentUser user,UUID id,Line line,BigDecimal budget) {
        var order=store.order(scope,line.orderId());
        LocalDateTime departure=LocalDateTime.parse(line.departure());
        LocalDateTime arrival=LocalDateTime.parse(line.arrival());
        List<StopInput> stops=List.of(
            new StopInput("PICKUP",line.origin(),departure,null,null,amount(order,"quantity"),string(order,"pickupContact"),null),
            new StopInput("DELIVERY",line.destination(),arrival,null,null,amount(order,"quantity"),string(order,"deliveryContact"),null));
        var input=new TripInput(List.of(line.orderId()),null,null,null,null,null,line.equipment(),null,
            line.vehicleId(),null,line.driverId(),null,departure,"PICKUP_DELIVERY",null,null,null,null,null,stops,"DRAFT",null,false);
        Map<String,Object> trip=planning.saveTrip(scope,null,input);
        UUID tripId=uuid(trip,"id");
        if (line.allocation()==Allocation.OWN_FLEET) {
            planning.requireReady(scope,tripId);
            return new AppliedLine(line.orderId(),line.reference(),tripId,string(trip,"reference"),null,null);
        }
        jdbc.update("INSERT INTO transport_schedule_subhire_trips(tenant_id,branch_id,proposal_id,trip_id) VALUES(?,?,?,?)",
            scope.tenantId(),scope.branchId(),id,tripId);
        var detail=tenders.makeDraft(user,scope.tenantId(),scope.branchId(),tripId,line.carrierId(),departure,
            LocalDateTime.parse(line.responseDue()),budget);
        if (!(detail.get("tender") instanceof Map<?,?> tender)) throw new IllegalStateException("Draft tender could not be verified");
        return new AppliedLine(line.orderId(),line.reference(),tripId,string(trip,"reference"),
            (UUID)tender.get("id"),(String)tender.get("reference"));
    }
}
