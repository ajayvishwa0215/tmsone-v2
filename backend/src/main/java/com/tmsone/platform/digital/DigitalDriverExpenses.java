package com.tmsone.platform.digital;

import static com.tmsone.platform.digital.DigitalDriverOperations.requireInternal;
import static com.tmsone.platform.digital.DigitalDriverStore.*;

import com.tmsone.platform.digital.DigitalAccess.Scope;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
class DigitalDriverExpenses {
    private static final Set<String> CLAIMABLE = Set.of("DISPATCHED","IN_TRANSIT","DELAYED","DELIVERED","CLOSED");
    private static final String EXPENSE = """
        SELECT id, driver_id, vehicle_id, category, incurred_on, amount, reference, status
        FROM digital_driver_expenses WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip AND id=:id
        """;

    private final DigitalDriverStore store;
    private final DigitalEvents events;
    private final TenantAccess access;

    DigitalDriverExpenses(DigitalDriverStore store, DigitalEvents events, TenantAccess access) {
        this.store=store;
        this.events=events;
        this.access=access;
    }

    @Transactional
    public Map<String,Object> submit(Scope scope,UUID tripId,DigitalDriverInputs.Expense input,MultipartFile file) {
        store.lock(scope);
        var trip=store.trip(scope,tripId);
        if (!CLAIMABLE.contains(trip.get("status"))) throw conflict("Dispatch the trip before recording an expense");
        UUID driver=store.driver(scope,trip,input.driverId());
        if (input.incurredOn().isAfter(now(scope).toLocalDate())) throw invalid("An expense cannot have a future date");
        LocalDateTime planned=(LocalDateTime)trip.get("plannedDispatchAt");
        if (planned!=null && input.incurredOn().isBefore(planned.toLocalDate().minusDays(1))) {
            throw invalid("This expense date is outside the trip's service period");
        }
        var contents=file==null || file.isEmpty() ? null : DigitalFiles.read(file);
        UUID id;
        try {
            id=store.id(scope,"""
                INSERT INTO digital_driver_expenses(tenant_id,branch_id,trip_id,driver_id,vehicle_id,category,incurred_on,
                    amount,reference,notes,file_name,content_type,file_bytes,submitted_by)
                VALUES(:tenant,:branch,:trip,:driver,:vehicle,:category,:date,:amount,:ref,:notes,:filename,:type,:bytes,:actor) RETURNING id
                """,tripId,"driver",driver,"vehicle",trip.get("vehicleId"),"category",input.category(),
                "date",input.incurredOn(),"amount",input.amount(),"ref",input.reference().strip(),"notes",text(input.notes()),
                "filename",contents==null ? null : contents.filename(),"type",contents==null ? null : contents.contentType(),
                "bytes",contents==null ? null : contents.bytes());
        } catch (DuplicateKeyException duplicate) {
            throw conflict("An active claim already uses this receipt reference");
        }
        events.record(scope,"driver.expense.submitted","driver_expense",id);
        return store.detail(scope,tripId);
    }

    @Transactional
    public Map<String,Object> review(CurrentUser user,Scope scope,UUID tripId,UUID id,DigitalDriverInputs.ExpenseReview input) {
        requireInternal(scope);
        store.lock(scope);
        store.trip(scope,tripId);
        var claim=store.one(scope,EXPENSE,"Trip expense",tripId,"id",id);
        if (!"SUBMITTED".equals(claim.get("status"))) throw conflict("This expense has already been reviewed");
        boolean verified="VERIFY".equals(input.decision());
        String note=verified ? text(input.note()) : required(input.note(),"Give the driver a reason for returning this claim");
        UUID fuel=null;
        UUID cost=null;
        if (verified) {
            if ("FUEL".equals(claim.get("category"))) {
                fuel=matchedFuel(scope,tripId,claim);
            } else {
                access.requireBranchPermission(user,scope.tenant(),scope.branch(),"finance.create");
                cost=postToll(scope,tripId,claim);
            }
        }
        try {
            store.update(scope,"""
                UPDATE digital_driver_expenses SET status=:status,review_note=:note,cost_id=:cost,fuel_fill_id=:fuel,
                    reviewed_by=:actor,reviewed_at=now()
                WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip AND id=:id
                """,tripId,"id",id,"status",verified ? "VERIFIED" : "RETURNED","note",note,"cost",cost,"fuel",fuel);
        } catch (DuplicateKeyException duplicate) {
            throw conflict("The cost or fuel fill is already linked to another claim");
        }
        events.record(scope,verified ? "driver.expense.verified" : "driver.expense.returned","driver_expense",id);
        return store.detail(scope,tripId);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public DigitalFiles.FileData download(Scope scope,UUID tripId,UUID id) {
        store.trip(scope,tripId);
        String owner=scope.internal() ? "" : " AND driver_id=:owner";
        var row=store.one(scope,"""
            SELECT file_name,content_type,file_bytes FROM digital_driver_expenses
            WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip AND id=:id AND file_bytes IS NOT NULL
            """+owner,"Claim receipt",tripId,"id",id,"owner",scope.subjectId());
        return new DigitalFiles.FileData((String)row.get("fileName"),(String)row.get("contentType"),(byte[])row.get("fileBytes"));
    }

    private UUID matchedFuel(Scope scope,UUID tripId,Map<String,Object> claim) {
        var matches=store.list(scope,"""
            SELECT f.id FROM fleet_fuel_fills f
            WHERE f.tenant_id=:tenant AND f.branch_id=:branch AND f.trip_id=:trip AND f.vehicle_id=:vehicle
                AND (f.driver_id IS NULL OR f.driver_id=:driver) AND lower(f.receipt_reference)=lower(:reference)
                AND f.total_amount=:amount AND (f.filled_at AT TIME ZONE :zone)::date=:date
            LIMIT 2
            """,tripId,"vehicle",claim.get("vehicleId"),"driver",claim.get("driverId"),"amount",claim.get("amount"),
            "reference",claim.get("reference"),"date",claim.get("incurredOn"));
        if (matches.size()!=1) throw conflict("Match this receipt to one existing Fleet Care fuel fill for the same trip, date and amount");
        return (UUID)matches.getFirst().get("id");
    }

    private UUID postToll(Scope scope,UUID tripId,Map<String,Object> claim) {
        String reference=(String)claim.get("reference");
        UUID cost=store.id(scope,"""
            INSERT INTO commercial_cost_actuals(tenant_id,branch_id,trip_id,vehicle_id,category,incurred_on,amount,reference,notes,posted_by)
            VALUES(:tenant,:branch,:trip,:vehicle,'TOLLS',:date,:amount,:reference,'Verified driver toll claim',:actor)
            ON CONFLICT DO NOTHING RETURNING id
            """,tripId,"vehicle",claim.get("vehicleId"),"date",claim.get("incurredOn"),"amount",claim.get("amount"),"reference",reference);
        if (cost==null) {
            cost=store.id(scope,"""
                SELECT c.id FROM commercial_cost_actuals c
                WHERE c.tenant_id=:tenant AND c.branch_id=:branch AND c.trip_id=:trip AND c.category='TOLLS'
                    AND lower(c.reference)=lower(:reference) AND c.incurred_on=:date AND c.amount=:amount AND c.reversal_of IS NULL
                    AND NOT EXISTS(SELECT 1 FROM commercial_cost_actuals r WHERE r.reversal_of=c.id)
                """,tripId,"reference",reference,"date",claim.get("incurredOn"),"amount",claim.get("amount"));
            if (cost==null) throw conflict("The receipt reference already belongs to a different or reversed toll cost");
        } else {
            events.record(scope,"driver.expense.cost_posted","commercial_actual_cost",cost);
        }
        return cost;
    }
}
