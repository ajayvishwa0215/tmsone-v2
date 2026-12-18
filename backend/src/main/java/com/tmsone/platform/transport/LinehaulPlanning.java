package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportCatalog.*;
import static com.tmsone.platform.transport.TransportStore.*;

import com.tmsone.platform.fleet.DriverAvailabilityCalendar;
import com.tmsone.platform.transport.LinehaulController.*;
import com.tmsone.platform.integrations.GeoModels.Coordinate;
import com.tmsone.platform.integrations.GeoModels.Directions;
import com.tmsone.platform.integrations.GeoModels.Matrix;
import com.tmsone.platform.integrations.GeoModels.Truck;
import com.tmsone.platform.integrations.GeoProviderSettings;
import com.tmsone.platform.integrations.GeoRoutingProvider;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Service
class LinehaulPlanning {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    record Visit(UUID id,String location,String type,LocalDateTime arrival,LocalDateTime leaves,int legMinutes) { }
    record Run(List<Visit> visits,BigDecimal distanceKm,int dutyMinutes,LocalDateTime finish) { }
    record Occurrence(LocalDateTime departure,LocalDateTime finish) { }
    record Result(String fingerprint,Run baseline,Run proposal,List<Occurrence> departures,List<String> blockers,
                  UUID roadPreviewId,RoadView road) { }
    record Waypoint(UUID id,String location,double latitude,double longitude) { }
    record RoadView(Matrix matrix,List<Waypoint> matrixOrder,List<List<Double>> geometry,OffsetDateTime calculatedAt) { }
    record SavedRoad(List<Waypoint> waypoints,List<List<Double>> geometry,Truck truck,OffsetDateTime calculatedAt) { }
    private record RoadState(List<UUID> sequence,Matrix matrix,Directions directions) { }
    private record Site(Point point,String location,String type,int dwell,boolean locked) { }

    private final TransportStore store;
    private final TransportPlanning planning;
    private final JdbcTemplate jdbc;
    private final GeoProviderSettings maps;
    private final GeoRoutingProvider routing;
    private final TransportBookings bookings;
    private final DriverAvailabilityCalendar availability;
    LinehaulPlanning(TransportStore store,TransportPlanning planning,JdbcTemplate jdbc,GeoProviderSettings maps,
            GeoRoutingProvider routing,TransportBookings bookings,DriverAvailabilityCalendar availability) {
        this.store=store;
        this.planning=planning;
        this.jdbc=jdbc;
        this.maps=maps;
        this.routing=routing;
        this.bookings=bookings;
        this.availability=availability;
    }

    public Result preview(TransportScope scope,UUID trip,Input input) {
        if (input.truck()==null) return calculate(scope,trip,input,null,null);
        maps.requireRouting(scope.tenantId(),scope.branchId());
        var tripRow=store.tripHeader(scope,trip);
        if (!Set.of("DRAFT","PLANNED").contains(string(tripRow,"status"))) throw conflict("Only pre-dispatch trips can be optimized");
        if (input.truck().grossTonnes()<amount(tripRow,"weightTonnes").doubleValue())
            throw invalid("Gross vehicle weight must include the load weight");
        Matrix matrix=routing.matrix(input.points().stream().map(LinehaulPlanning::coordinate).toList(),input.truck());
        Result proposal=calculate(scope,trip,input,matrix,null);
        if (proposal.proposal()==null||!proposal.blockers().isEmpty()) return proposal;
        List<UUID> order=proposal.proposal().visits().stream().map(Visit::id).toList();
        var points=order.stream().map(id->input.points().stream().filter(point->point.id().equals(id)).findFirst().orElseThrow())
            .map(LinehaulPlanning::coordinate).toList();
        var road=new RoadState(order,matrix,routing.directions(points,input.truck()));
        Result finalPlan=calculate(scope,trip,input,matrix,road);
        if (finalPlan.proposal()==null||!finalPlan.blockers().isEmpty()) return finalPlan;
        jdbc.update("DELETE FROM transport_road_previews WHERE tenant_id=? AND branch_id=? AND expires_at<=clock_timestamp()",
            scope.tenantId(),scope.branchId());
        UUID id=jdbc.queryForObject("""
            INSERT INTO transport_road_previews(tenant_id,branch_id,trip_id,actor_id,fingerprint,calculation)
            VALUES (?,?,?,?,?,cast(? AS jsonb)) RETURNING id
            """,UUID.class,scope.tenantId(),scope.branchId(),trip,scope.userId(),finalPlan.fingerprint(),JSON.writeValueAsString(road));
        return new Result(finalPlan.fingerprint(),finalPlan.baseline(),finalPlan.proposal(),finalPlan.departures(),finalPlan.blockers(),id,finalPlan.road());
    }

    @Transactional
    public Result apply(TransportScope scope,UUID trip,Commit request) {
        store.lockBranch(scope);
        var road=loadPreview(scope,trip,request);
        Result result=calculate(scope,trip,request.input(),road==null?null:road.matrix(),road);
        if (!result.fingerprint().equals(request.fingerprint())) throw conflict("The trip changed. Preview the linehaul plan again");
        if (result.proposal()==null || !result.blockers().isEmpty()) throw conflict("Resolve the linehaul constraints before applying");
        if (request.input().departure().isBefore(store.localNow(scope))) throw conflict("Choose a future departure");
        var previousRoute=store.trip(scope,trip).get("route");
        BigDecimal tolls=BigDecimal.ZERO, fuel=BigDecimal.ZERO;
        if (previousRoute instanceof Map<?,?> route) {
            if (route.get("tolls") instanceof BigDecimal value) tolls=value;
            if (route.get("fuel") instanceof BigDecimal value) fuel=value;
        }
        jdbc.update("""
            UPDATE transport_stops SET sequence=sequence+100 WHERE tenant_id=? AND branch_id=? AND trip_id=?
            """,scope.tenantId(),scope.branchId(),trip);
        int sequence=0;
        for (Visit visit : result.proposal().visits()) {
            jdbc.update("""
                UPDATE transport_stops SET sequence=?,appointment_at=? WHERE tenant_id=? AND branch_id=? AND trip_id=? AND id=?
                """,++sequence,visit.arrival(),scope.tenantId(),scope.branchId(),trip,visit.id());
        }
        jdbc.update("""
            UPDATE transport_trips SET planned_dispatch_at=?,updated_at=now() WHERE tenant_id=? AND branch_id=? AND id=?
            """,request.input().departure(),scope.tenantId(),scope.branchId(),trip);
        var estimate=new TransportInputs.RouteInput(road==null?"Optimized linehaul estimate":"Valhalla truck route",result.proposal().distanceKm().max(new BigDecimal("0.01")),
            Math.max(1,result.proposal().dutyMinutes()),tolls,fuel,BigDecimal.ZERO,"FASTEST");
        planning.saveRoute(scope,trip,estimate);
        if (road!=null) {
            var ordered=road.sequence().stream().map(id->result.road().matrixOrder().stream().filter(point->point.id().equals(id)).findFirst().orElseThrow()).toList();
            jdbc.update("""
                INSERT INTO transport_route_geometries(tenant_id,branch_id,trip_id,waypoints,line,truck,calculated_at)
                VALUES (?,?,?,cast(? AS jsonb),cast(? AS jsonb),cast(? AS jsonb),?)
                """,scope.tenantId(),scope.branchId(),trip,JSON.writeValueAsString(ordered),JSON.writeValueAsString(road.directions().geometry()),
                JSON.writeValueAsString(request.input().truck()),road.directions().calculatedAt());
        }
        if ("PLANNED".equals(store.tripHeader(scope,trip).get("status"))) planning.requireReady(scope,trip);
        store.audit(scope,"linehaul.applied","transport_trip",trip);
        return result;
    }

    @Transactional(readOnly=true)
    public SavedRoad saved(TransportScope scope,UUID trip) {
        store.tripHeader(scope,trip);
        var saved=store.first(scope,"""
            SELECT waypoints::text,line::text,truck::text,calculated_at FROM transport_route_geometries
            WHERE tenant_id=? AND branch_id=? AND trip_id=?
            """,trip);
        if(saved==null) return null;
        List<Waypoint> waypoints=JSON.readValue(string(saved,"waypoints"),new TypeReference<>() { });
        var stops=store.stops(scope,trip);
        if(!stops.stream().map(row->uuid(row,"id")).toList().equals(waypoints.stream().map(Waypoint::id).toList())
            || !stops.stream().map(row->string(row,"location")).toList().equals(waypoints.stream().map(Waypoint::location).toList())) return null;
        return new SavedRoad(waypoints,JSON.readValue(string(saved,"line"),new TypeReference<>() { }),
            JSON.readValue(string(saved,"truck"),Truck.class),(OffsetDateTime)saved.get("calculatedAt"));
    }

    private RoadState loadPreview(TransportScope scope,UUID trip,Commit request) {
        if (request.input().truck()==null) {
            if (request.roadPreviewId()!=null) throw invalid("Choose the reviewed routing mode");
            return null;
        }
        maps.requireRouting(scope.tenantId(),scope.branchId());
        var saved=store.first(scope,"""
            SELECT fingerprint,calculation::text FROM transport_road_previews
            WHERE tenant_id=? AND branch_id=? AND trip_id=? AND actor_id=? AND id=? AND expires_at>clock_timestamp()
            """,trip,scope.userId(),request.roadPreviewId());
        if (saved==null||!request.fingerprint().equals(saved.get("fingerprint"))) throw conflict("Preview the truck route again");
        return JSON.readValue(string(saved,"calculation"),RoadState.class);
    }

    private Result calculate(TransportScope scope,UUID id,Input input,Matrix matrix,RoadState road) {
        Map<String,Object> trip=store.trip(scope,id);
        if (!Set.of("DRAFT","PLANNED").contains(string(trip,"status"))) throw conflict("Only pre-dispatch trips can be optimized");
        if (input.departure().getYear()<2000 || input.departure().getYear()>2100
                || !Double.isFinite(input.roadFactor())) throw invalid("Departure or road factor is outside the supported range");
        var stops=store.rows(scope,"""
            SELECT id,type,location,status,dwell_minutes,appointment_at,sequence FROM transport_stops
            WHERE tenant_id=? AND branch_id=? AND trip_id=? ORDER BY sequence
            """,id);
        Map<UUID,Point> points=new HashMap<>();
        for (Point p : input.points()) {
            if (points.put(p.id(),p)!=null || !Double.isFinite(p.latitude()) || !Double.isFinite(p.longitude())
                || p.opens()!=null && p.closes()!=null && p.closes().isBefore(p.opens())) throw invalid("Check stop coordinates and windows");
        }
        if (points.size()!=stops.size()) throw conflict("The trip stops changed. Reload the trip");
        List<Map<String,Object>> orders=store.executionLane(scope,id)==null?store.linkedOrders(scope,id):List.of();
        List<Site> sites=new ArrayList<>();
        for (Map<String,Object> stop : stops) {
            Point point=points.get(uuid(stop,"id"));
            if (point==null || !"PENDING".equals(stop.get("status"))) throw conflict("Only pending trip stops can be optimized");
            String type=string(stop,"type");
            if (stop.get("appointmentAt") instanceof LocalDateTime saved && !point.fixed()
                    && (point.opens()==null || point.closes()==null)) {
                throw invalid("Enter both window limits for a movable stop with a saved appointment");
            }
            if (point.fixed() && stop.get("appointmentAt") instanceof LocalDateTime saved) {
                point=new Point(point.id(),point.latitude(),point.longitude(),saved,saved,true);
            }
            LocalDateTime opens=point.opens(), closes=point.closes();
            for (var order : orders) {
                if ("PICKUP".equals(type)&&string(order,"pickupLocation").equalsIgnoreCase(string(stop,"location"))) {
                    LocalDateTime appointment=timestamp(order,"pickupAt");
                    if (appointment!=null&&(opens==null||appointment.isAfter(opens))) opens=appointment;
                }
                if ("DELIVERY".equals(type)&&string(order,"deliveryLocation").equalsIgnoreCase(string(stop,"location"))) {
                    LocalDateTime deadline=timestamp(order,"deliveryAt");
                    if (deadline!=null&&(closes==null||deadline.isBefore(closes))) closes=deadline;
                }
            }
            point=new Point(point.id(),point.latitude(),point.longitude(),opens,closes,point.fixed());
            sites.add(new Site(point,string(stop,"location"),type,(Integer)stop.get("dwellMinutes"),
                sites.isEmpty() || point.fixed() || !Set.of("PICKUP","DELIVERY").contains(type)));
        }
        var search=new Search(sites,input,matrix);
        Run baseline=search.run(sites,false);
        search.choose(new ArrayList<>(),new boolean[sites.size()]);
        Run chosen=search.best;
        List<String> blockers=new ArrayList<>();
        if (chosen==null) blockers.add(matrix==null?"WINDOW_PRECEDENCE_OR_SHIFT":"ROAD_MATRIX_CONSTRAINTS");
        if (road!=null) {
            if (chosen==null||!road.sequence().equals(chosen.visits().stream().map(Visit::id).toList()))
                throw conflict("The stop sequence changed. Preview the truck route again");
            var selected=road.sequence().stream().map(pointId->sites.stream().filter(site->site.point().id().equals(pointId)).findFirst().orElseThrow()).toList();
            search.setRoute(selected,road.directions());
            chosen=search.run(selected,true);
            if (chosen==null) blockers.add("ROAD_DIRECTIONS_CONSTRAINTS");
        }
        if (chosen!=null) {
            var booking = new TransportBookings.Booking(id, string(trip,"reference"), string(trip,"status"),
                uuid(trip,"vehicleId"), uuid(trip,"trailerId"), uuid(trip,"driverId"), uuid(trip,"helperId"),
                uuid(trip,"containerId"), input.departure(), chosen.finish());
            if (bookings.conflicts(scope, booking)) blockers.add("RESOURCE_OVERLAP");
            if (!driverAvailable(scope, booking.driverId(), booking.startsAt(), booking.endsAt())
                    || !driverAvailable(scope, booking.helperId(), booking.startsAt(), booking.endsAt())) {
                blockers.add("DRIVER_CALENDAR_UNAVAILABLE");
            }
        }
        UUID vehicle=uuid(trip,"vehicleId");
        if (vehicle!=null) {
            var resource=store.require(scope,"""
                SELECT f.effective_availability AS availability,r.capacity_tonnes,r.equipment,r.expiry_date,r.insurance_expiry,f.blocking_due_on
                FROM transport_resources r JOIN fleet_resource_readiness f
                    ON (f.tenant_id,f.branch_id,f.resource_id)=(r.tenant_id,r.branch_id,r.id)
                WHERE r.tenant_id=? AND r.branch_id=? AND r.id=?
                ""","Vehicle",vehicle);
            if (!"AVAILABLE".equals(resource.get("availability"))) blockers.add("VEHICLE_UNAVAILABLE");
            if (resource.get("expiryDate") instanceof java.time.LocalDate expiry && expiry.isBefore(input.departure().toLocalDate()))
                blockers.add("VEHICLE_UNAVAILABLE");
            if (resource.get("insuranceExpiry") instanceof java.time.LocalDate expiry && expiry.isBefore(input.departure().toLocalDate()))
                blockers.add("VEHICLE_UNAVAILABLE");
            if (resource.get("blockingDueOn") instanceof java.time.LocalDate due && !due.isAfter(input.departure().toLocalDate()))
                blockers.add("VEHICLE_UNAVAILABLE");
            BigDecimal capacity=amount(resource,"capacityTonnes");
            if (capacity==null || capacity.compareTo(amount(trip,"weightTonnes"))<0) blockers.add("PAYLOAD");
            String required=string(trip,"equipment");
            String actual=string(resource,"equipment");
            if (!"ANY".equals(required) && !"ANY".equals(actual) && !Objects.equals(required,actual)) blockers.add("EQUIPMENT");
        }
        var departures=new ArrayList<Occurrence>();
        if (chosen!=null) for (int i=0;i<input.occurrences();i++) {
            var departure=input.departure().plusDays((long)i*input.intervalDays());
            departures.add(new Occurrence(departure,departure.plusMinutes(chosen.dutyMinutes())));
        }
        String fingerprint=fingerprint(id+"|"+trip.get("updatedAt")+"|"+trip.get("vehicleId")+"|"+trip.get("driverId")
            +"|"+stops+"|"+input+"|"+chosen+"|"+blockers);
        RoadView view=matrix==null?null:new RoadView(matrix,input.points().stream().map(p->new Waypoint(p.id(),
            sites.stream().filter(site->site.point().id().equals(p.id())).findFirst().orElseThrow().location(),p.latitude(),p.longitude())).toList(),
            road==null?List.of():road.directions().geometry(),road==null?null:road.directions().calculatedAt());
        return new Result(fingerprint,baseline,chosen,departures,List.copyOf(new LinkedHashSet<>(blockers)),null,view);
    }

    private boolean driverAvailable(TransportScope scope, UUID driver, LocalDateTime start, LocalDateTime end) {
        return driver == null || availability.available(scope.tenantId(), scope.branchId(), driver, start, end);
    }

    private static Coordinate coordinate(Point point) { return Coordinate.from(point.latitude(),point.longitude()); }

    private static String fingerprint(String material) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException problem) {
            throw new IllegalStateException(problem);
        }
    }

    private static final class Search {
        final List<Site> source;
        final Input input;
        final double[][] kilometres;
        final int[][] minutes;
        Run best;

        Search(List<Site> source,Input input,Matrix matrix) {
            this.source=source;
            this.input=input;
            int size=source.size();
            kilometres=new double[size][size];
            minutes=new int[size][size];
            Map<UUID,Integer> indices=new HashMap<>();
            for (int i=0;i<input.points().size();i++) indices.put(input.points().get(i).id(),i);
            for (int a=0;a<size;a++) for (int b=0;b<size;b++) {
                Point from=source.get(a).point(),to=source.get(b).point();
                if (matrix==null) {
                    kilometres[a][b]=distance(from,to)*input.roadFactor();
                    minutes[a][b]=(int)Math.ceil(60*kilometres[a][b]/input.speed());
                } else {
                    int row=indices.get(from.id()),col=indices.get(to.id());
                    kilometres[a][b]=matrix.kilometres()[row][col];
                    int seconds=matrix.seconds()[row][col];
                    minutes[a][b]=seconds<0?-1:(seconds+59)/60;
                }
            }
        }

        void setRoute(List<Site> ordered,Directions directions) {
            for (int leg=0;leg<directions.legs().size();leg++) {
                int from=source.indexOf(ordered.get(leg)),to=source.indexOf(ordered.get(leg+1));
                kilometres[from][to]=directions.legs().get(leg).kilometres();
                minutes[from][to]=(directions.legs().get(leg).seconds()+59)/60;
            }
        }

        void choose(List<Site> order,boolean[] used) {
            int position=order.size();
            if (position==source.size()) {
                Run candidate=run(order,true);
                if (candidate!=null && (best==null || candidate.dutyMinutes()<best.dutyMinutes()
                        || candidate.dutyMinutes()==best.dutyMinutes() && candidate.distanceKm().compareTo(best.distanceKm())<0)) best=candidate;
                return;
            }
            for (int i=0;i<source.size();i++) {
                Site site=source.get(i);
                if (used[i] || source.get(position).locked() && i!=position || site.locked() && i!=position) continue;
                if ("DELIVERY".equals(site.type()) && hasUnvisitedPickup(used)) continue;
                used[i]=true;
                order.add(site);
                choose(order,used);
                order.removeLast();
                used[i]=false;
            }
        }

        boolean hasUnvisitedPickup(boolean[] used) {
            for (int i=0;i<used.length;i++) if (!used[i] && "PICKUP".equals(source.get(i).type())) return true;
            return false;
        }

        Run run(List<Site> order,boolean strict) {
            LocalDateTime time=input.departure();
            double distance=0;
            int driving=0;
            int previous=-1;
            List<Visit> visits=new ArrayList<>();
            for (Site site : order) {
                int index=source.indexOf(site);
                int leg=previous<0?0:minutes[previous][index];
                if (leg<0) return null;
                if (leg>270 && strict) return null;
                if (leg>0 && driving+leg>270) {
                    if (input.breakMinutes()<45 && strict) return null;
                    time=time.plusMinutes(input.breakMinutes());
                    driving=0;
                }
                if (previous>=0) distance+=kilometres[previous][index];
                time=time.plusMinutes(leg);
                if (site.point().opens()!=null && time.isBefore(site.point().opens())) time=site.point().opens();
                LocalDateTime finish=time.plusMinutes(site.dwell());
                if (strict && (site.point().closes()!=null && time.isAfter(site.point().closes())
                        || ChronoUnit.MINUTES.between(input.departure(),finish)>input.shiftMinutes())) return null;
                visits.add(new Visit(site.point().id(),site.location(),site.type(),time,finish,leg));
                driving="FUEL_REST".equals(site.type()) && site.dwell()>=45?0:driving+leg;
                time=finish;
                previous=index;
            }
            long duty=ChronoUnit.MINUTES.between(input.departure(),time);
            return new Run(List.copyOf(visits),BigDecimal.valueOf(distance).setScale(2,RoundingMode.HALF_UP),
                (int)Math.min(Integer.MAX_VALUE,duty),time);
        }

        static double distance(Point a,Point b) {
            double lat=Math.toRadians(b.latitude()-a.latitude());
            double lon=Math.toRadians(b.longitude()-a.longitude());
            double chord=Math.pow(Math.sin(lat/2),2)+Math.cos(Math.toRadians(a.latitude()))*
                Math.cos(Math.toRadians(b.latitude()))*Math.pow(Math.sin(lon/2),2);
            return 12742*Math.asin(Math.sqrt(Math.min(1,chord)));
        }
    }
}
