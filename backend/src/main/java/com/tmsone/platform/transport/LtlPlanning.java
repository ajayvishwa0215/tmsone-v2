package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportCatalog.*;
import static com.tmsone.platform.transport.TransportStore.*;

import com.tmsone.platform.transport.LtlPlanningController.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class LtlPlanning {
    private static final Set<String> SHARED=Set.of("PART_LOAD","STANDARD","MULTI_DROP","PRIMARY","SECONDARY","LAST_MILE","INTER_BRANCH");
    private static final int LOOKBACK=56;
    private static final String LANE_FILTER="""
        AND lower(btrim(pickup_location))=lower(btrim(?)) AND lower(btrim(delivery_location))=lower(btrim(?))
        AND service_type IN ('PART_LOAD','STANDARD','MULTI_DROP','PRIMARY','SECONDARY','LAST_MILE','INTER_BRANCH')
        AND status NOT IN ('DRAFT','CANCELLED')
        """;

    record Candidate(UUID id,String code,String name,BigDecimal payload,BigDecimal loadPercent,String equipment) { }
    record Preview(String fingerprint,List<String> references,String origin,String destination,LocalDateTime latestPickup,
                   LocalDateTime estimatedDelivery,BigDecimal weight,BigDecimal pallets,List<Candidate> vehicles,List<String> blockers) { }
    record Lane(String origin,String destination,long orders) { }
    record Day(LocalDate day,long booked,Integer forecastOrders,BigDecimal projectedTonnes,boolean history) { }
    record Forecast(LocalDate businessDate,int historyDays,List<Lane> lanes,Lane selected,List<Day> days,long historicalOrders) { }

    private final TransportStore store;
    private final TransportCatalog catalog;
    private final JdbcTemplate jdbc;
    LtlPlanning(TransportStore store,TransportCatalog catalog,JdbcTemplate jdbc) {
        this.store=store;
        this.catalog=catalog;
        this.jdbc=jdbc;
    }

    @Transactional(readOnly=true)
    public Preview preview(TransportScope scope,Input input) {
        return calculate(scope,input);
    }

    @Transactional
    public Map<String,Object> apply(TransportScope scope,Commit request) {
        store.lockBranch(scope);
        var past=store.first(scope,"""
            SELECT actor_id,fingerprint,load_id FROM transport_ltl_commits WHERE tenant_id=? AND branch_id=? AND request_id=?
            """,request.requestId());
        if (past!=null) {
            if (!scope.userId().equals(past.get("actorId")) || !request.fingerprint().equals(past.get("fingerprint")))
                throw conflict("This confirmation key is already in use");
            var saved=store.load(scope,uuid(past,"loadId"));
            if (!request.vehicleId().equals(saved.get("vehicleId"))) throw conflict("This confirmation key is already in use");
            return saved;
        }
        var plan=calculate(scope,request.input());
        if (!plan.fingerprint().equals(request.fingerprint()) || !plan.blockers().isEmpty())
            throw conflict("Order or fleet availability changed. Review a fresh LTL proposal");
        var choice=plan.vehicles().stream().filter(vehicle->vehicle.id().equals(request.vehicleId())).findFirst()
            .orElseThrow(()->conflict("Choose a vehicle from the reviewed proposal"));
        var load=catalog.createLoad(scope,new TransportInputs.LoadInput(request.input().orderIds(),choice.id(),choice.equipment(),
            "LTL · " + plan.references().getFirst(),null));
        UUID id=uuid(load,"id");
        jdbc.update("""
            INSERT INTO transport_ltl_commits(tenant_id,branch_id,request_id,actor_id,fingerprint,load_id)
            VALUES(?,?,?,?,?,?)
            """,scope.tenantId(),scope.branchId(),request.requestId(),scope.userId(),request.fingerprint(),id);
        store.audit(scope,"ltl.consolidated","transport_load",id);
        return load;
    }

    private Preview calculate(TransportScope scope,Input input) {
        var orders=catalog.selectedOrders(scope,input.orderIds()).stream()
            .sorted(Comparator.comparing((Map<String,Object> o)->timestamp(o,"pickupAt")).thenComparing(o->string(o,"reference"))).toList();
        var first=orders.getFirst();
        var last=orders.getLast();
        var pickup=timestamp(last,"pickupAt");
        var arrival=pickup.plusMinutes(input.travelMinutes());
        String origin=string(first,"pickupLocation");
        String destination=string(first,"deliveryLocation");
        List<String> issues=new ArrayList<>();
        if (orders.stream().anyMatch(o->!SHARED.contains(string(o,"serviceType")) || !"BOOKED".equals(o.get("status"))
                || o.get("tripId")!=null || o.get("loadId")!=null)) issues.add("UNAVAILABLE_OR_DEDICATED");
        if (orders.stream().anyMatch(o->!origin.strip().equalsIgnoreCase(string(o,"pickupLocation").strip())
                || !destination.strip().equalsIgnoreCase(string(o,"deliveryLocation").strip()))) issues.add("DIFFERENT_LANES");
        if (!timestamp(first,"pickupAt").isAfter(store.localNow(scope)) || timestamp(first,"pickupAt").plusMinutes(input.pickupTolerance()).isBefore(pickup)
                || orders.stream().anyMatch(o->timestamp(o,"deliveryAt")==null || timestamp(o,"deliveryAt").isBefore(arrival))) issues.add("APPOINTMENTS");
        var equipment=orders.stream().map(o->string(o,"equipment")).filter(value->!"ANY".equals(value)).distinct().toList();
        if (equipment.size()>1) issues.add("INCOMPATIBLE_EQUIPMENT");
        BigDecimal weight=sum(orders,"weightTonnes");
        if (orders.stream().anyMatch(o->amount(o,"weightTonnes").signum()<=0)) issues.add("MISSING_WEIGHT");
        BigDecimal pallets=orders.stream().filter(o->string(o,"unit").strip().matches("(?iu)pallets?|plt|منصات?|طبليات?"))
            .map(o->amount(o,"quantity")).reduce(BigDecimal.ZERO,BigDecimal::add);
        String required=equipment.isEmpty()?"ANY":equipment.getFirst();
        var resources=issues.isEmpty()?vehicles(scope,weight,pallets,required,timestamp(first,"pickupAt"),arrival):List.<Map<String,Object>>of();
        List<Candidate> vehicles=resources.stream().map(v->new Candidate(uuid(v,"id"),string(v,"code"),string(v,"name"),amount(v,"capacityTonnes"),
            weight.multiply(BigDecimal.valueOf(100)).divide(amount(v,"capacityTonnes"),1,RoundingMode.HALF_UP),
            "ANY".equals(required)?string(v,"equipment"):required)).toList();
        if (issues.isEmpty() && vehicles.isEmpty()) issues.add("NO_CAPACITY");
        var references=orders.stream().map(o->string(o,"reference")).toList();
        List<String> orderVersion=orders.stream().map(o->o.get("id")+":"+o.get("updatedAt")+":"+o.get("status")).toList();
        String signature=digest(input.toString()+orderVersion+resources+issues);
        return new Preview(signature,references,origin,destination,pickup,arrival,weight,pallets,vehicles,issues);
    }

    private List<Map<String,Object>> vehicles(TransportScope scope,BigDecimal weight,BigDecimal pallets,String equipment,
            LocalDateTime first,LocalDateTime arrival) {
        return store.rows(scope,"""
            SELECT r.id,r.code,r.name,coalesce(r.equipment,'ANY') AS equipment,r.capacity_tonnes,r.capacity_pallets,
                   r.expiry_date,r.insurance_expiry,f.blocking_due_on
            FROM transport_resources r JOIN fleet_resource_readiness f
              ON (f.tenant_id,f.branch_id,f.resource_id)=(r.tenant_id,r.branch_id,r.id)
            WHERE r.tenant_id=? AND r.branch_id=? AND r.kind='VEHICLE' AND f.effective_availability='AVAILABLE'
              AND r.ownership IS DISTINCT FROM 'SUBCONTRACTED' AND r.capacity_tonnes>0 AND r.capacity_tonnes>=?
              AND coalesce(r.capacity_pallets,0)>=? AND (?='ANY' OR r.equipment=?)
              AND (r.expiry_date IS NULL OR r.expiry_date>=?) AND (r.insurance_expiry IS NULL OR r.insurance_expiry>=?)
              AND (f.blocking_due_on IS NULL OR f.blocking_due_on>?)
              AND NOT EXISTS (
                SELECT 1 FROM transport_trips t LEFT JOIN transport_routes q
                  ON (q.tenant_id,q.branch_id,q.trip_id)=(t.tenant_id,t.branch_id,t.id)
                WHERE (t.tenant_id,t.branch_id,t.vehicle_id)=(r.tenant_id,r.branch_id,r.id)
                  AND t.status IN ('DRAFT','PLANNED','DISPATCHED','IN_TRANSIT','DELAYED')
                  AND (t.planned_dispatch_at IS NULL OR (t.planned_dispatch_at<? AND greatest(t.latest_eta,
                    t.planned_dispatch_at+make_interval(mins=>coalesce(q.duration_minutes,120)),
                    (SELECT max(s.appointment_at+make_interval(mins=>s.dwell_minutes)) FROM transport_stops s
                     WHERE (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id)))>?)))
            ORDER BY r.capacity_tonnes,r.code,r.id LIMIT 12
            """,weight,pallets,equipment,equipment,arrival.toLocalDate(),arrival.toLocalDate(),arrival.toLocalDate(),arrival,first);
    }

    @Transactional(readOnly=true)
    public Forecast forecast(TransportScope scope,int days,String origin,String destination) {
        if (days<1||days>14) throw invalid("Choose a forecast horizon from 1 to 14 days");
        var today=store.localNow(scope).toLocalDate();
        var from=today.minusDays(LOOKBACK);
        List<Lane> lanes=store.rows(scope,"""
            SELECT min(btrim(pickup_location)) AS origin,min(btrim(delivery_location)) AS destination,count(*) AS orders
            FROM transport_orders WHERE tenant_id=? AND branch_id=? AND pickup_at>=? AND pickup_at<?
                AND service_type IN ('PART_LOAD','STANDARD','MULTI_DROP','PRIMARY','SECONDARY','LAST_MILE','INTER_BRANCH')
                AND status NOT IN ('DRAFT','CANCELLED')
            GROUP BY lower(btrim(pickup_location)),lower(btrim(delivery_location))
            ORDER BY count(*) DESC,lower(btrim(pickup_location)),lower(btrim(delivery_location)) LIMIT 60
            """,from.atStartOfDay(),today.plusDays(days).atStartOfDay()).stream()
            .map(row->new Lane(string(row,"origin"),string(row,"destination"),((Number)row.get("orders")).longValue())).toList();
        Lane selected=lanes.stream().filter(lane->lane.origin().equals(origin)&&lane.destination().equals(destination)).findFirst()
            .orElse(lanes.isEmpty()?null:lanes.getFirst());
        if (selected==null) return new Forecast(today,LOOKBACK,lanes,null,List.of(),0);
        var daily=store.rows(scope,"""
            SELECT cast(pickup_at AS date) AS day,count(*) AS orders,sum(weight_tonnes) AS tonnes
            FROM transport_orders WHERE tenant_id=? AND branch_id=? AND pickup_at>=? AND pickup_at<?
            """+LANE_FILTER+" GROUP BY cast(pickup_at AS date)",
            from.atStartOfDay(),today.plusDays(days).atStartOfDay(),selected.origin(),selected.destination());
        Map<LocalDate,Map<String,Object>> byDate=new HashMap<>();
        daily.forEach(row->byDate.put((LocalDate)row.get("day"),row));
        long history=daily.stream().filter(row->((LocalDate)row.get("day")).isBefore(today)).mapToLong(LtlPlanning::orders).sum();
        List<Day> series=new ArrayList<>();
        for (LocalDate day=from;day.isBefore(today.plusDays(days));day=day.plusDays(1)) {
            Map<String,Object> actual=byDate.getOrDefault(day,Map.of());
            long count=orders(actual);
            BigDecimal tonnes=amount(actual,"tonnes");
            if (day.isBefore(today)) {
                series.add(new Day(day,count,null,tonnes,true));
                continue;
            }
            var weekday=day.getDayOfWeek();
            var sample=daily.stream().filter(row->{
                LocalDate date=(LocalDate)row.get("day");
                return date.isBefore(today)&&date.getDayOfWeek()==weekday;
            }).toList();
            int forecast=(int)Math.max(count,Math.round(sample.stream().mapToLong(LtlPlanning::orders).sum()/8.0));
            BigDecimal forecastTonnes=sample.stream().map(row->amount(row,"tonnes")).reduce(BigDecimal.ZERO,BigDecimal::add)
                .divide(BigDecimal.valueOf(8),2,RoundingMode.HALF_UP).max(tonnes);
            series.add(new Day(day,count,history==0?null:forecast,history==0?tonnes:forecastTonnes,false));
        }
        return new Forecast(today,LOOKBACK,lanes,selected,series,history);
    }

    @Transactional(readOnly=true)
    public List<Map<String,Object>> evidence(TransportScope scope,String origin,String destination,LocalDate day) {
        var today=store.localNow(scope).toLocalDate();
        if (origin.length()>240||destination.length()>240||day.isBefore(today.minusDays(LOOKBACK))||!day.isBefore(today.plusDays(14)))
            throw invalid("Select a lane and date from the forecast");
        return store.rows(scope,"""
            SELECT id,reference,service_type,status,pickup_at,delivery_at,weight_tonnes FROM transport_orders
            WHERE tenant_id=? AND branch_id=? AND pickup_at>=? AND pickup_at<?
            """+LANE_FILTER+" ORDER BY pickup_at,reference LIMIT 100",day.atStartOfDay(),day.plusDays(1).atStartOfDay(),origin,destination);
    }

    private static long orders(Map<String,Object> row) { return ((Number)row.getOrDefault("orders",0)).longValue(); }
    private static String digest(String input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException problem) {
            throw new IllegalStateException(problem);
        }
    }
}
