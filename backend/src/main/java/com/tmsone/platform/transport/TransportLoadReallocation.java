package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportCatalog.*;
import static com.tmsone.platform.transport.TransportStore.*;

import com.tmsone.platform.transport.TransportInputs.LoadInput;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
class TransportLoadReallocation {
    private static final String HISTORY = """
        SELECT id,source_load_id,target_load_id,actor_id,requested_operation,preview_token,evidence::text AS evidence,applied_at
        FROM transport_load_reallocations WHERE tenant_id=? AND branch_id=?
        """;
    private final JdbcTemplate jdbc;
    private final TransportStore store;
    private final TransportCatalog catalog;
    private final ObjectMapper json;

    TransportLoadReallocation(JdbcTemplate jdbc, TransportStore store, TransportCatalog catalog, ObjectMapper json) {
        this.jdbc=jdbc;
        this.store=store;
        this.catalog=catalog;
        this.json=json;
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Preview preview(TransportScope scope, UUID loadId, Plan input) {
        return prepare(scope, loadId, normalize(input)).preview();
    }

    @Transactional
    public Receipt apply(TransportScope scope, UUID loadId, Apply request) {
        store.lockBranch(scope);
        Plan plan=normalize(request.plan());
        String operation=hash(plan);
        var previous=store.first(scope, HISTORY+" AND id=?", request.requestId());
        if (previous!=null) {
            if (!loadId.equals(uuid(previous,"sourceLoadId")) || !scope.userId().equals(uuid(previous,"actorId"))
                    || !operation.equals(string(previous,"requestedOperation"))
                    || !request.previewToken().equals(string(previous,"previewToken"))) {
                throw conflict("This reallocation request has already been used");
            }
            return receipt(previous);
        }
        Planned prepared=prepare(scope, loadId, plan);
        Preview preview=prepared.preview();
        if (!request.previewToken().equals(preview.previewToken())) {
            throw conflict("The load or its resources changed. Preview the move again.");
        }

        for (UUID order : plan.orderIds()) {
            jdbc.update("""
                DELETE FROM transport_load_orders WHERE tenant_id=? AND branch_id=? AND load_id=? AND order_id=?
                """,scope.tenantId(),scope.branchId(),loadId,order);
            jdbc.update("""
                UPDATE transport_orders SET load_id=NULL,status='BOOKED',updated_at=now()
                WHERE tenant_id=? AND branch_id=? AND id=? AND load_id=? AND trip_id IS NULL
                """,scope.tenantId(),scope.branchId(),order,loadId);
            store.audit(scope,"order.reallocated","transport_order",order);
        }
        updateLoad(scope,loadId,preview.sourceAfter(),prepared.remaining());

        UUID target=plan.targetLoadId();
        Card targetAfter=preview.targetAfter();
        if (plan.destination()==Destination.NEW_LOAD) {
            var created=catalog.createLoad(scope,new LoadInput(plan.orderIds(),plan.vehicleId(),targetAfter.equipment(),
                plan.name(),targetAfter.capacityTonnes()));
            target=uuid(created,"id");
            targetAfter=new Card(target,string(created,"reference"),targetAfter.status(),targetAfter.equipment(),targetAfter.orders(),
                targetAfter.weightTonnes(),targetAfter.pallets(),targetAfter.capacityTonnes(),targetAfter.capacityPallets(),
                targetAfter.firstPickup(),targetAfter.lastPickup(),targetAfter.firstDeliveryDeadline(),targetAfter.ordersWithoutDeadline());
        } else if (plan.destination()==Destination.EXISTING_LOAD) {
            append(scope,target,plan.orderIds());
            updateLoad(scope,target,targetAfter,prepared.targetRows());
            store.audit(scope,"load.reallocation_received","transport_load",target);
        }
        store.audit(scope,"load.reallocated","transport_load",loadId);

        var evidence=new Evidence(plan.destination(),preview.orders(),preview.sourceBefore(),preview.sourceAfter(),
            preview.targetBefore(),targetAfter);
        jdbc.update("""
            INSERT INTO transport_load_reallocations
                (id,tenant_id,branch_id,source_load_id,target_load_id,actor_id,requested_operation,preview_token,evidence)
            VALUES (?,?,?,?,?,?,?,?,CAST(? AS jsonb))
            """,request.requestId(),scope.tenantId(),scope.branchId(),loadId,target,scope.userId(),operation,
            request.previewToken(),json.writeValueAsString(evidence));
        return receipt(store.require(scope,HISTORY+" AND id=?","Reallocation",request.requestId()));
    }

    List<Receipt> history(TransportScope scope, UUID loadId) {
        store.load(scope,loadId);
        return store.rows(scope,HISTORY+" AND (source_load_id=? OR target_load_id=?) ORDER BY applied_at DESC,id DESC LIMIT 100",
            loadId,loadId).stream().map(this::receipt).toList();
    }

    private Planned prepare(TransportScope scope, UUID loadId, Plan plan) {
        var source=store.load(scope,loadId);
        List<Map<String,Object>> sourceRows=eligibleLinkedRows(scope,source);
        Set<UUID> picked=new HashSet<>(plan.orderIds());
        var selected=sourceRows.stream().filter(row->picked.contains(uuid(row,"id"))).toList();
        if (selected.size()!=picked.size()) throw conflict("One or more selected orders are no longer on this load");
        var remaining=sourceRows.stream().filter(row->!picked.contains(uuid(row,"id"))).toList();
        var sourceVehicle=catalog.resource(scope,uuid(source,"vehicleId"),"VEHICLE");
        Card sourceBefore=loadCard(source, sourceRows, sourceVehicle, "PLANNED");
        Card sourceAfter=loadCard(source, remaining, sourceVehicle, remaining.isEmpty()?"CANCELLED":"PLANNED");

        Card targetBefore=null;
        Card targetAfter=null;
        Map<String,Object> target=null;
        Map<String,Object> vehicle=null;
        List<Map<String,Object>> targetRows=List.of();
        if (plan.destination()==Destination.EXISTING_LOAD) {
            if (loadId.equals(plan.targetLoadId())) throw invalid("Choose a different destination load");
            target=store.load(scope,plan.targetLoadId());
            targetRows=eligibleLinkedRows(scope,target);
            vehicle=catalog.resource(scope,uuid(target,"vehicleId"),"VEHICLE");
            targetBefore=loadCard(target,targetRows,vehicle,"PLANNED");
        } else if (plan.destination()==Destination.NEW_LOAD) {
            vehicle=catalog.resource(scope,plan.vehicleId(),"VEHICLE");
        }

        if (plan.destination()!=Destination.QUEUE) {
            var projected=new ArrayList<>(targetRows);
            projected.addAll(selected);
            targetAfter=checkedTargetCard(target,vehicle,plan,projected);
            targetRows=projected;
        }
        var orders=selected.stream().map(row->new MovedOrder(uuid(row,"id"),string(row,"reference"),string(row,"customerReference"))).toList();
        var fingerprint=new Inputs(plan,source,sourceRows,sourceVehicle,target,targetRows,vehicle);
        return new Planned(new Preview(hash(fingerprint),plan.destination(),orders,sourceBefore,sourceAfter,targetBefore,targetAfter),
            remaining,targetRows);
    }

    private Card checkedTargetCard(Map<String,Object> load, Map<String,Object> vehicle, Plan plan, List<Map<String,Object>> rows) {
        if (rows.size()>100) throw invalid("A destination load can contain up to 100 orders");
        if (vehicle!=null && !"AVAILABLE".equals(vehicle.get("availability"))) throw conflict("Destination vehicle is unavailable");
        String equipment=compatibleEquipment(rows,load==null?plan.equipment():string(load,"equipment"));
        checkMatch(equipment,vehicle,"vehicle");
        checkPallets(rows,vehicle);
        BigDecimal requested=load==null?plan.capacityTonnes():optionalAmount(load,"capacityTonnes");
        BigDecimal capacity=minimumPositive(requested,optionalAmount(vehicle,"capacityTonnes"));
        if (capacity==null) capacity=standardCapacity(equipment);
        if (sum(rows,"weightTonnes").compareTo(capacity)>0) throw invalid("Combined order weight exceeds destination load capacity");
        return card(load==null?null:uuid(load,"id"),load==null?null:string(load,"reference"),"PLANNED",equipment,capacity,vehicle,rows);
    }

    private List<Map<String,Object>> eligibleLinkedRows(TransportScope scope, Map<String,Object> load) {
        if (!"PLANNED".equals(load.get("status")) || load.get("tripId")!=null) {
            throw conflict("Only an unassigned planned load can be reallocated");
        }
        UUID loadId=uuid(load,"id");
        List<Map<String,Object>> rows=store.rows(scope,ORDER_SELECT+" AND o.load_id=? ORDER BY o.id",loadId);
        var actual=rows.stream().map(row->uuid(row,"id")).toList();
        if (rows.isEmpty() || !actual.equals(load.get("orderIds")) ||
                rows.stream().anyMatch(row->!"PLANNED".equals(row.get("status")) || row.get("tripId")!=null)) {
            throw conflict("Load membership changed. Refresh before reallocating these orders.");
        }
        return rows;
    }

    private static Card loadCard(Map<String,Object> load,List<Map<String,Object>> rows,Map<String,Object> vehicle,String status) {
        return card(uuid(load,"id"),string(load,"reference"),status,string(load,"equipment"),
            optionalAmount(load,"capacityTonnes"),vehicle,rows);
    }

    private static Card card(UUID id,String reference,String status,String equipment,BigDecimal capacity,
            Map<String,Object> vehicle,List<Map<String,Object>> rows) {
        var pickups=rows.stream().map(row->timestamp(row,"pickupAt")).filter(java.util.Objects::nonNull).toList();
        var deadlines=rows.stream().map(row->timestamp(row,"deliveryAt")).filter(java.util.Objects::nonNull).toList();
        BigDecimal pallets=rows.stream().filter(row->Set.of("PALLET","PALLETS").contains(string(row,"unit").toUpperCase(Locale.ROOT)))
            .map(row->amount(row,"quantity")).reduce(BigDecimal.ZERO,BigDecimal::add);
        return new Card(id,reference,status,equipment,rows.size(),sum(rows,"weightTonnes"),pallets,capacity,
            optionalAmount(vehicle,"capacityPallets"),pickups.stream().min(Comparator.naturalOrder()).orElse(null),
            pickups.stream().max(Comparator.naturalOrder()).orElse(null),deadlines.stream().min(Comparator.naturalOrder()).orElse(null),
            rows.size()-deadlines.size());
    }

    private void append(TransportScope scope, UUID target, List<UUID> orders) {
        for (UUID order : orders) {
            jdbc.update("INSERT INTO transport_load_orders (tenant_id,branch_id,load_id,order_id) VALUES (?,?,?,?)",
                scope.tenantId(),scope.branchId(),target,order);
            jdbc.update("""
                UPDATE transport_orders SET load_id=?,status='PLANNED',updated_at=now()
                WHERE tenant_id=? AND branch_id=? AND id=?
                """,target,scope.tenantId(),scope.branchId(),order);
        }
    }

    private void updateLoad(TransportScope scope,UUID id,Card after,List<Map<String,Object>> orders) {
        jdbc.update("""
            UPDATE transport_loads SET status=?,equipment=?,capacity_tonnes=?,total_weight_tonnes=?,total_quantity=?,total_rate=?
            WHERE tenant_id=? AND branch_id=? AND id=?
            """,after.status(),after.equipment(),after.capacityTonnes(),after.weightTonnes(),
            sum(orders,"quantity"),sum(orders,"rate"),scope.tenantId(),scope.branchId(),id);
    }

    private Receipt receipt(Map<String,Object> row) {
        return new Receipt(uuid(row,"id"),uuid(row,"sourceLoadId"),uuid(row,"targetLoadId"),uuid(row,"actorId"),
            (OffsetDateTime)row.get("appliedAt"),json.readValue(string(row,"evidence"),Evidence.class));
    }

    private String hash(Object value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(value)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static BigDecimal optionalAmount(Map<String,Object> row,String key) {
        return row!=null && row.get(key)!=null ? amount(row,key) : null;
    }

    private static Plan normalize(Plan input) {
        if (new HashSet<>(input.orderIds()).size()!=input.orderIds().size()) throw invalid("An order may be selected only once");
        var ids=input.orderIds().stream().sorted().toList();
        return switch (input.destination()) {
            case QUEUE -> new Plan(ids,Destination.QUEUE,null,null,null,null,null);
            case EXISTING_LOAD -> {
                if (input.targetLoadId()==null) throw invalid("Select a destination load");
                yield new Plan(ids,Destination.EXISTING_LOAD,input.targetLoadId(),null,null,null,null);
            }
            case NEW_LOAD -> new Plan(ids,Destination.NEW_LOAD,null,input.vehicleId(),clean(input.equipment()),clean(input.name()),
                input.capacityTonnes()==null?null:input.capacityTonnes().stripTrailingZeros());
        };
    }

    enum Destination { QUEUE, NEW_LOAD, EXISTING_LOAD }
    record Plan(@NotNull @Size(min=1,max=100) List<@NotNull UUID> orderIds,@NotNull Destination destination,
                UUID targetLoadId,UUID vehicleId,@Pattern(regexp="CURTAIN_SIDE|REEFER|FLATBED|TANKER|LOWBED|BOX_TRUCK|ANY") String equipment,
                @Size(max=180) String name,@DecimalMin(value="0",inclusive=false) @Digits(integer=9,fraction=3) BigDecimal capacityTonnes) { }
    record Apply(@NotNull @Valid Plan plan,@NotNull UUID requestId,@NotNull @Pattern(regexp="[a-f0-9]{64}") String previewToken) { }
    record Card(UUID id,String reference,String status,String equipment,int orders,BigDecimal weightTonnes,BigDecimal pallets,
                BigDecimal capacityTonnes,BigDecimal capacityPallets,LocalDateTime firstPickup,LocalDateTime lastPickup,
                LocalDateTime firstDeliveryDeadline,int ordersWithoutDeadline) { }
    record MovedOrder(UUID id,String reference,String customerReference) { }
    record Preview(String previewToken,Destination destination,List<MovedOrder> orders,Card sourceBefore,Card sourceAfter,
                   Card targetBefore,Card targetAfter) { }
    record Evidence(Destination destination,List<MovedOrder> orders,Card sourceBefore,Card sourceAfter,Card targetBefore,Card targetAfter) { }
    record Receipt(UUID id,UUID sourceLoadId,UUID targetLoadId,UUID actorId,OffsetDateTime appliedAt,Evidence evidence) { }
    private record Planned(Preview preview,List<Map<String,Object>> remaining,List<Map<String,Object>> targetRows) { }
    private record Inputs(Plan plan,Map<String,Object> source,List<Map<String,Object>> sourceRows,Map<String,Object> sourceVehicle,
                          Map<String,Object> target,List<Map<String,Object>> targetRows,Map<String,Object> vehicle) { }
}
