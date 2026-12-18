package com.tmsone.platform.projects;

import static com.tmsone.platform.projects.ProjectStore.JSON;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;

@Service
class ProjectService {
    private static final Set<String> CLOSED = Set.of("COMPLETED","CANCELLED");
    private static final Set<String> DELIVERED = Set.of("DELIVERED","CLOSED");
    private static final TypeReference<List<ProjectInputs.Material>> MATERIALS = new TypeReference<>() { };
    private static final TypeReference<List<ProjectInputs.CommissionRate>> COMMISSIONS = new TypeReference<>() { };
    private static final TypeReference<Map<String,Object>> SNAPSHOT = new TypeReference<>() { };
    private static final ProjectInputs.CostRates NO_COST_RATES = new ProjectInputs.CostRates(null,null,null,null,null);
    private final ProjectStore store;
    private final NamedParameterJdbcTemplate jdbc;

    ProjectService(ProjectStore store, NamedParameterJdbcTemplate jdbc) {
        this.store = store;
        this.jdbc = jdbc;
    }

    Map<String,Object> workspace(ProjectStore.Scope scope) {
        return store.workspace(scope);
    }

    Map<String,Object> lookups(ProjectStore.Scope scope) {
        return store.lookups(scope);
    }

    Map<String,Object> overview(ProjectStore.Scope scope, UUID projectId) {
        var project = store.project(scope,projectId);
        project.put("hasAvailableContainer",store.hasAvailableContainer(scope,projectId));
        return project;
    }

    Map<String,Object> project(ProjectStore.Scope scope, UUID projectId) {
        var project = store.project(scope,projectId);
        project.put("jobs",store.jobs(scope,projectId));
        project.put("containers",store.containers(scope,projectId));
        return project;
    }

    Map<String,Object> job(ProjectStore.Scope scope, UUID projectId, UUID jobId) {
        return store.job(scope,projectId,jobId);
    }

    @Transactional
    public Map<String,Object> reopen(ProjectStore.Scope scope, UUID id, int version, String reason) {
        store.lockBranch(scope);
        var current = store.project(scope,id);
        requireVersion(current,version);
        if (!"COMPLETED".equals(current.get("status"))) throw conflict("Only a completed project can be reopened");
        var params = scope.params().addValue("id",id).addValue("reason",reason.strip());
        jdbc.update("""
            UPDATE transport_projects SET status='IN_PROGRESS',version=version+1,updated_at=now()
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """,params);
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (:tenant,:actor,'transport.project.reopened','transport_project',CAST(:id AS text),
                jsonb_build_object('branchId',CAST(:branch AS text),'reason',CAST(:reason AS text)))
            """,params);
        return project(scope,id);
    }

    @Transactional
    public Map<String,Object> saveProject(ProjectStore.Scope scope, UUID id, ProjectInputs.Project input) {
        return saveProject(scope,id,input,null);
    }

    @Transactional
    public Map<String,Object> importProject(ProjectStore.Scope scope, ProjectInputs.Project input, String key) {
        return saveProject(scope,null,input,key);
    }

    private Map<String,Object> saveProject(ProjectStore.Scope scope, UUID id, ProjectInputs.Project input, String importKey) {
        store.lockBranch(scope);
        var current = id == null ? Map.<String,Object>of() : store.project(scope,id);
        requireVersion(current,input.version());
        if (input.endDate()!=null && input.endDate().isBefore(input.startDate())) throw invalid("Project end cannot be before its start");
        if (CLOSED.contains(current.getOrDefault("status",""))) throw conflict("This project is closed");
        if (id != null && !Objects.equals(current.get("customerId"),input.customerId())
                && ((Number)current.get("jobCount")).longValue()>0) {
            throw conflict("The customer cannot change while the project has jobs");
        }
        store.one("""
            SELECT id FROM transport_customers WHERE tenant_id=:tenant AND branch_id=:branch AND id=:customer
              AND (active OR id=CAST(:previous AS uuid))
            """,scope.params().addValue("customer",input.customerId()).addValue("previous",current.get("customerId")),"Customer not found in this branch");
        if (input.contractId()!=null) {
            store.one("""
                SELECT id FROM commercial_contracts WHERE tenant_id=:tenant AND branch_id=:branch AND id=:contract AND customer_id=:customer
                """,scope.params().addValue("contract",input.contractId()).addValue("customer",input.customerId()),"Contract not found for this customer");
        }
        String status = input.status()==null ? (String)current.getOrDefault("status","SCHEDULED") : input.status();
        boolean requiresContainer = input.containerRequired()==null ? Boolean.TRUE.equals(current.get("containerRequired")) : input.containerRequired();
        verifyProjectStatus(scope,id,(String)current.get("status"),status,requiresContainer);
        var materials = normalizedMaterials(scope,input.materials()==null ? materials(current) : input.materials());
        var rates = input.costRates()==null ? costRates(current) : input.costRates();
        var commissions = commissionRates(input.commissionRates()==null ? commissions(current) : input.commissionRates());
        var snapshot = snapshot(input,"version","name","projectType","customerId","contractId","quotationReference","status",
            "bookingDate","startDate","endDate","quantity","unit","weightTonnes","containerRequired","containers");
        snapshot.put("materials",materials);
        snapshot.put("costRates",rates);
        snapshot.put("commissionRates",commissions);
        snapshot.put("mobileSync",Boolean.TRUE.equals(input.mobileSync()));
        if (importKey!=null) snapshot.put("excelImportKey",importKey);
        else if (current.containsKey("excelImportKey")) snapshot.put("excelImportKey",current.get("excelImportKey"));
        String unit = clean(input.unit());
        if (unit==null) unit = (String)current.getOrDefault("unit","UNIT");
        var params = scope.params().addValue("id",id).addValue("name",input.name().strip()).addValue("type",input.projectType())
            .addValue("customer",input.customerId()).addValue("contract",input.contractId()).addValue("quotation",clean(input.quotationReference()))
            .addValue("status",status).addValue("booking",input.bookingDate()).addValue("start",input.startDate()).addValue("end",input.endDate())
            .addValue("quantity",ProjectCosting.zero(input.quantity())).addValue("unit",unit.toUpperCase(Locale.ROOT))
            .addValue("weight",input.weightTonnes()).addValue("container",requiresContainer)
            .addValue("details",JSON.writeValueAsString(snapshot));
        UUID saved = id;
        try {
            if (id==null) {
                saved = jdbc.queryForObject("""
                    INSERT INTO transport_projects(tenant_id,branch_id,name,project_type,customer_id,contract_id,quotation_reference,status,
                        booking_date,start_date,end_date,quantity,unit,weight_tonnes,container_required,details,created_by)
                    VALUES (:tenant,:branch,:name,:type,:customer,:contract,:quotation,:status,
                        :booking,:start,:end,:quantity,:unit,:weight,:container,CAST(:details AS jsonb),:actor) RETURNING id
                    """,params,UUID.class);
            } else {
                jdbc.update("""
                    UPDATE transport_projects SET name=:name,project_type=:type,customer_id=:customer,contract_id=:contract,
                        quotation_reference=:quotation,status=:status,booking_date=:booking,start_date=:start,end_date=:end,
                        quantity=:quantity,unit=:unit,weight_tonnes=:weight,container_required=:container,details=CAST(:details AS jsonb),
                        version=version+1,updated_at=now()
                    WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                    """,params);
            }
            if (input.containers()!=null) saveContainers(scope,saved,input.containers());
        } catch (DuplicateKeyException failure) {
            throw conflict("A project reference or container number is already in use");
        }
        audit(scope,"transport.project."+(id==null ? "created" : "updated"),"transport_project",saved);
        return project(scope,saved);
    }

    @Transactional
    public Map<String,Object> saveJob(ProjectStore.Scope scope, UUID projectId, UUID id, ProjectInputs.Job input) {
        store.lockBranch(scope);
        var project = store.project(scope,projectId);
        var current = id==null ? Map.<String,Object>of() : store.job(scope,projectId,id);
        requireVersion(current,input.version());
        verifyOpen(project,current);
        String status = (String)current.getOrDefault("status","SCHEDULED");
        if (input.status()!=null && !status.equals(input.status())) throw conflict("Use a job action to change its status");
        if (input.endAt()!=null && input.endAt().isBefore(input.startAt())) throw invalid("Job end cannot be before its start");
        var previousOrder = (UUID)current.get("orderId");
        var orderId = input.orderId();
        store.lockOrders(scope,Stream.of(previousOrder,orderId).filter(Objects::nonNull).distinct().toList());
        if (store.reserved(scope,previousOrder) || store.reserved(scope,orderId)) throw conflict("An invoice reserves the linked order");
        var order = orderId==null ? Map.<String,Object>of() : store.order(scope,orderId);
        if (orderId!=null) {
            if (!Objects.equals(order.get("customerId"),project.get("customerId"))) throw invalid("Choose an order from the project customer");
            if ("CANCELLED".equals(order.get("status"))) throw conflict("The linked order is cancelled");
            var claims = store.rows("""
                SELECT id FROM transport_project_jobs WHERE tenant_id=:tenant AND branch_id=:branch AND order_id=:order
                    AND status<>'CANCELLED' AND id IS DISTINCT FROM CAST(:job AS uuid)
                """,scope.params().addValue("order",orderId).addValue("job",id));
            if (!claims.isEmpty()) throw conflict("The order is already linked to another project job");
        }
        UUID tripId = input.tripId()==null ? (UUID)order.get("tripId") : input.tripId();
        if (tripId!=null && orderId==null) throw invalid("Link a transport order before selecting a trip");
        var trip = tripId==null ? Map.<String,Object>of() : store.trip(scope,orderId,tripId);
        if ("CANCELLED".equals(trip.get("status"))) throw conflict("The linked trip is cancelled");
        verifyContainer(scope,projectId,id,input.containerId(),Boolean.TRUE.equals(project.get("containerRequired")),trip);
        verifyConsignee(scope,input.consigneeId(),(UUID)project.get("customerId"));
        var source = input.routeSource()==null ? "PROJECT" : input.routeSource();
        var route = route(scope,source,input,project,order);
        var assets = assets(scope,input,trip);
        var list = input.materials()!=null ? input.materials()
            : id!=null ? materials(current)
            : materials(project).stream().filter(material -> material.laneId()==null || Objects.equals(material.laneId(),route.laneId())).toList();
        var materials = normalizedMaterials(scope,list);
        var rates = input.costRates()==null ? costRates(id==null ? project : current) : input.costRates();
        var commissions = commissionRates(input.commissionRates()==null ? commissions(id==null ? project : current) : input.commissionRates());
        var distance = first(input.distanceKm(),first((BigDecimal)trip.get("distanceKm"),route.distance()));
        var costDistance = first(input.costDistanceKm(),distance);
        int trips = input.trips()==null ? 1 : input.trips();
        var totals = ProjectCosting.calculate(new ProjectCosting.Inputs(store.decimals(scope),ProjectCosting.zero(distance),
            ProjectCosting.zero(costDistance),trips,input.days(),materials,rates,commissions,input.allowance(),input.overtime(),
            input.extraCommission(),input.extraHelperCommission(),input.externalCost(),input.advanceAmount(),
            (BigDecimal)order.get("rate"),(BigDecimal)order.get("quantity"),(String)order.get("unit")));
        var snapshot = snapshot(input,"version","status","deliveryOrderReference","containerId","orderId","tripId","startAt","endAt","executionMode");
        snapshot.putAll(assets);
        snapshot.put("laneId",route.laneId());
        snapshot.put("routeSource",route.source());
        snapshot.put("originId",route.originId());
        snapshot.put("destinationId",route.destinationId());
        snapshot.put("originName",route.originName());
        snapshot.put("destinationName",route.destinationName());
        snapshot.put("distanceKm",distance);
        snapshot.put("costDistanceKm",costDistance);
        snapshot.put("trips",trips);
        snapshot.put("materials",materials);
        snapshot.put("costRates",rates);
        snapshot.put("commissionRates",commissions);
        var params = scope.params().addValue("project",projectId).addValue("id",id).addValue("order",orderId)
            .addValue("trip",tripId).addValue("container",input.containerId()).addValue("deliveryOrder",clean(input.deliveryOrderReference()))
            .addValue("start",input.startAt()).addValue("end",input.endAt())
            .addValue("mode",input.executionMode()==null ? "INTERNAL" : input.executionMode())
            .addValue("details",JSON.writeValueAsString(snapshot)).addValue("totals",JSON.writeValueAsString(totals));
        UUID saved = id;
        try {
            if (id==null) {
                saved = jdbc.queryForObject("""
                    INSERT INTO transport_project_jobs(tenant_id,branch_id,project_id,delivery_order_reference,status,
                        order_id,trip_id,container_id,start_at,end_at,execution_mode,details,totals,created_by)
                    VALUES (:tenant,:branch,:project,:deliveryOrder,'SCHEDULED',
                        :order,:trip,:container,:start,:end,:mode,CAST(:details AS jsonb),CAST(:totals AS jsonb),:actor)
                    RETURNING id
                    """,params,UUID.class);
                jdbc.update("""
                    UPDATE transport_project_jobs SET delivery_order_reference='DO-' || reference
                    WHERE tenant_id=:tenant AND branch_id=:branch AND project_id=:project AND id=:id
                        AND delivery_order_reference IS NULL
                    """, params.addValue("id", saved));
            } else {
                jdbc.update("""
                    UPDATE transport_project_jobs SET delivery_order_reference=coalesce(:deliveryOrder,delivery_order_reference,'DO-' || reference),
                        order_id=:order,trip_id=:trip,
                        container_id=:container,start_at=:start,end_at=:end,execution_mode=:mode,
                        details=CAST(:details AS jsonb),totals=CAST(:totals AS jsonb),version=version+1,updated_at=now()
                    WHERE tenant_id=:tenant AND branch_id=:branch AND project_id=:project AND id=:id
                    """,params);
            }
        } catch (DuplicateKeyException failure) {
            throw conflict("The selected transport order or container is already assigned");
        }
        audit(scope,"transport.project_job."+(id==null ? "created" : "updated"),"transport_project_job",saved);
        return store.job(scope,projectId,saved);
    }

    @Transactional
    public Map<String,Object> action(ProjectStore.Scope scope,UUID projectId,UUID jobId,ProjectInputs.Action input) {
        store.lockBranch(scope);
        var project = store.project(scope,projectId);
        var job = store.job(scope,projectId,jobId);
        requireVersion(job,input.version());
        verifyOpen(project,job);
        UUID orderId = (UUID)job.get("orderId");
        String status = (String)job.get("status");
        store.lockOrders(scope,orderId==null ? List.of() : List.of(orderId));
        if (store.reserved(scope,orderId)) throw conflict("An invoice reserves the linked order");
        String next = switch (input.action()) {
            case "START" -> {
                if (!"SCHEDULED".equals(status)) throw conflict("Only a scheduled job can be started");
                yield "IN_PROGRESS";
            }
            case "COMPLETE" -> {
                if (orderId==null || !DELIVERED.contains(store.order(scope,orderId).get("status"))) {
                    throw conflict("Record delivery in Tracking & POD before completing this job");
                }
                if (job.get("tripId") instanceof UUID tripId && !DELIVERED.contains(store.trip(scope,orderId,tripId).get("status"))) {
                    throw conflict("Complete delivery for the linked trip before completing this job");
                }
                yield "COMPLETED";
            }
            case "CANCEL" -> {
                if (orderId!=null && DELIVERED.contains(store.order(scope,orderId).get("status"))) {
                    throw conflict("A job linked to a delivered order cannot be cancelled");
                }
                yield "CANCELLED";
            }
            default -> throw invalid("Select a supported job action");
        };
        jdbc.update("""
            UPDATE transport_project_jobs SET status=:status,version=version+1,updated_at=now()
            WHERE tenant_id=:tenant AND branch_id=:branch AND project_id=:project AND id=:id
            """,scope.params().addValue("status",next).addValue("project",projectId).addValue("id",jobId));
        audit(scope,"transport.project_job."+next.toLowerCase(Locale.ROOT),"transport_project_job",jobId);
        return store.job(scope,projectId,jobId);
    }

    Map<String,Object> billing(ProjectStore.Scope scope, UUID projectId, UUID jobId) {
        var job = store.job(scope,projectId,jobId);
        String reason;
        if (!"COMPLETED".equals(job.get("status"))) {
            reason = "JOB_NOT_COMPLETED";
        } else if ("CANCELLED".equals(store.project(scope,projectId).get("status"))) {
            reason = "PROJECT_CANCELLED";
        } else if (job.get("orderId")==null) {
            reason = "ORDER_NOT_LINKED";
        } else if (job.get("invoiceReference")!=null) {
            reason = "ORDER_ALREADY_RESERVED";
        } else {
            var readiness = store.order(scope,(UUID)job.get("orderId"));
            boolean ready = DELIVERED.contains(readiness.get("status")) && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM transport_pods p
                    JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(p.tenant_id,p.branch_id,p.trip_id)
                    WHERE p.tenant_id=:tenant AND p.branch_id=:branch AND p.order_id=:order AND p.trip_id=:trip
                      AND t.status IN ('DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED','CLOSED')
                      AND (p.signature IN ('RECEIVER_SIGNED','DIGITAL_CONFIRMATION') OR p.file_name IS NOT NULL))
                """,scope.params().addValue("order",job.get("orderId")).addValue("trip",readiness.get("tripId")),Boolean.class));
            reason = ready ? "READY" : "POD_REQUIRED";
        }
        var result = new LinkedHashMap<String,Object>();
        result.put("eligible","READY".equals(reason));
        result.put("reason",reason);
        result.put("orderId",job.get("orderId"));
        result.put("orderReference",job.get("orderReference"));
        result.put("tripId",job.get("tripId"));
        result.put("invoiceReference",job.get("invoiceReference"));
        return result;
    }

    Map<String,Object> links(ProjectStore.Scope scope, UUID projectId) {
        var project = store.project(scope,projectId);
        var params = scope.params().addValue("customer",project.get("customerId"));
        var orders = store.rows("""
            SELECT id,reference,status,trip_id AS "tripId",pickup_location AS "pickupLocation",delivery_location AS "deliveryLocation"
            FROM transport_orders WHERE tenant_id=:tenant AND branch_id=:branch AND customer_id=:customer AND status<>'CANCELLED'
            ORDER BY created_at DESC LIMIT 500
            """,params);
        var trips = store.rows("""
            SELECT t.id,t.reference,t.status,j.order_id AS "orderId"
            FROM transport_trips t JOIN transport_trip_orders j ON (j.tenant_id,j.branch_id,j.trip_id)=(t.tenant_id,t.branch_id,t.id)
            JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.id)=(j.tenant_id,j.branch_id,j.order_id)
            WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND o.customer_id=:customer AND t.status<>'CANCELLED'
            ORDER BY t.created_at DESC LIMIT 500
            """,params);
        return Map.of("orders",orders,"trips",trips);
    }

    private void verifyProjectStatus(ProjectStore.Scope scope, UUID id, String previous, String status, boolean requiresContainer) {
        if (id==null) {
            if (CLOSED.contains(status)) throw invalid("Create the project in an open status");
            return;
        }
        var counts = store.one("""
            SELECT count(*) FILTER (WHERE status='COMPLETED') AS completed,
                count(*) FILTER (WHERE status IN ('SCHEDULED','IN_PROGRESS')) AS active,
                count(*) FILTER (WHERE status<>'CANCELLED' AND container_id IS NULL) AS missing_container
            FROM transport_project_jobs WHERE tenant_id=:tenant AND branch_id=:branch AND project_id=:project
            """,scope.params().addValue("project",id),"Project not found");
        long active = ((Number)counts.get("active")).longValue();
        long completed = ((Number)counts.get("completed")).longValue();
        if ("COMPLETED".equals(status) && (active>0 || completed==0)) {
            throw conflict("Complete or cancel the outstanding jobs before completing their project");
        }
        if ("CANCELLED".equals(status) && (active>0 || completed>0)) {
            throw conflict("A project with active or completed jobs cannot be cancelled");
        }
        if (requiresContainer && ((Number)counts.get("missing_container")).longValue()>0) {
            throw conflict("Assign containers to existing jobs before requiring containers for the project");
        }
        if ("IN_PROGRESS".equals(previous) && "SCHEDULED".equals(status)) throw conflict("An active project cannot return to scheduled");
    }

    private void verifyContainer(ProjectStore.Scope scope,UUID projectId,UUID jobId,UUID containerId,boolean required,Map<String,Object> trip) {
        if (containerId==null) {
            if (required) throw invalid("Select an unused container from this project's manifest");
            return;
        }
        var containers = store.containers(scope,projectId);
        var container = containers.stream().filter(row -> containerId.equals(row.get("id"))).findFirst()
            .orElseThrow(() -> invalid("Select a container from this project's manifest"));
        if (container.get("assignedJobId")!=null && !Objects.equals(jobId,container.get("assignedJobId"))) {
            throw conflict("The project container is already assigned to another job");
        }
        if (container.get("containerMasterId") instanceof UUID master && trip.get("containerId") instanceof UUID tripMaster
                && !master.equals(tripMaster)) throw conflict("The job container differs from the transport trip container");
    }

    private void verifyConsignee(ProjectStore.Scope scope, UUID consignee, UUID customer) {
        if (consignee==null) return;
        var match = store.master(scope,"CONSIGNEE",consignee).path("details");
        if (!customer.toString().equals(match.path("customerId").asText(""))) throw invalid("Choose a consignee for the project customer");
    }

    private record Route(String source,UUID laneId,UUID originId,UUID destinationId,String originName,String destinationName,BigDecimal distance) { }

    private Route route(ProjectStore.Scope scope,String source,ProjectInputs.Job input,Map<String,Object> project,Map<String,Object> order) {
        var projectLanes = materials(project).stream().map(ProjectInputs.Material::laneId).filter(Objects::nonNull).distinct().toList();
        UUID laneId = input.laneId();
        if ("PROJECT".equals(source)) {
            if (projectLanes.isEmpty()) {
                if (laneId!=null) throw invalid("Select All routes to use a lane outside the project");
                source = "ALL";
            } else {
                if (laneId==null) laneId = projectLanes.getFirst();
                if (!projectLanes.contains(laneId)) throw invalid("Select a lane used by this project");
            }
        }
        UUID origin = input.originId();
        UUID destination = input.destinationId();
        BigDecimal distance = null;
        if (laneId!=null) {
            var lane = store.master(scope,"LANE",laneId).path("details");
            origin = UUID.fromString(lane.path("originId").asText());
            destination = UUID.fromString(lane.path("destinationId").asText());
            if (lane.path("distanceKm").isNumber()) distance = lane.path("distanceKm").decimalValue();
        }
        if (Objects.equals(origin,destination) && origin!=null) throw invalid("Choose different origin and destination locations");
        String originName = origin!=null ? store.master(scope,"LOCATION",origin).path("name").asText() : (String)order.get("originName");
        String destinationName = destination!=null ? store.master(scope,"LOCATION",destination).path("name").asText() : (String)order.get("destinationName");
        if (originName==null || destinationName==null) throw invalid("Select a lane or enter the origin and destination sites");
        if (input.costStartLocationId()!=null) store.master(scope,"LOCATION",input.costStartLocationId());
        if (input.costEndLocationId()!=null) store.master(scope,"LOCATION",input.costEndLocationId());
        for (var stop : input.stopovers()==null ? List.<ProjectInputs.Stopover>of() : input.stopovers()) {
            store.master(scope,"LOCATION",stop.locationId());
        }
        return new Route(source,laneId,origin,destination,originName,destinationName,distance);
    }

    private Map<String,Object> assets(ProjectStore.Scope scope,ProjectInputs.Job input,Map<String,Object> trip) {
        var result = new LinkedHashMap<String,Object>();
        UUID vehicle = resource(scope,"VEHICLE",input.vehicleId(),(UUID)trip.get("vehicleId"));
        UUID trailer = resource(scope,"TRAILER",input.trailerId(),(UUID)trip.get("trailerId"));
        UUID driver = resource(scope,"DRIVER",input.driverId(),(UUID)trip.get("driverId"));
        UUID helper = resource(scope,"DRIVER",input.helperId(),(UUID)trip.get("helperId"));
        if (driver!=null && driver.equals(helper)) throw invalid("Choose different people for driver and helper");
        result.put("vehicleId",vehicle);
        result.put("trailerId",trailer);
        result.put("driverId",driver);
        result.put("helperId",helper);
        result.put("equipment",first(clean(input.equipment()),(String)trip.get("equipment")));
        return result;
    }

    private UUID resource(ProjectStore.Scope scope,String kind,UUID entered,UUID assigned) {
        if (entered!=null && assigned!=null && !entered.equals(assigned)) throw conflict("The selected resource differs from the linked trip assignment");
        UUID id = first(entered,assigned);
        if (id!=null) store.one("""
            SELECT id FROM transport_resources WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id AND kind=:kind
            """,scope.params().addValue("id",id).addValue("kind",kind),"Transport resource not found in this branch");
        return id;
    }

    private List<ProjectInputs.Material> normalizedMaterials(ProjectStore.Scope scope,List<ProjectInputs.Material> input) {
        List<ProjectInputs.Material> output = new ArrayList<>();
        Set<UUID> ids = new HashSet<>();
        var chargeCodes = input.stream().flatMap(m -> m.charges()==null ? Stream.empty() : m.charges().stream())
            .map(c -> c.chargeCode().strip().toUpperCase(Locale.ROOT)).distinct().toList();
        if (!chargeCodes.isEmpty()) {
            var rows = jdbc.queryForList("""
                SELECT upper(code) FROM master_data_records WHERE tenant_id=:tenant AND branch_id=:branch AND kind='CHARGE_CODE'
                    AND upper(code) IN (:codes)
                """,scope.params().addValue("codes",chargeCodes),String.class);
            if (!new HashSet<>(rows).containsAll(chargeCodes)) throw invalid("Select a valid charge code from this branch");
        }
        for (var line : input) {
            UUID id = line.id()==null ? UUID.randomUUID() : line.id();
            if (!ids.add(id)) throw invalid("Material line identifiers must be unique");
            if (line.laneId()!=null) store.master(scope,"LANE",line.laneId());
            String description = clean(line.description());
            if (line.materialId()!=null) {
                var commodity = store.master(scope,"COMMODITY",line.materialId());
                if (description==null) description = commodity.path("name").asText();
            }
            if (description==null) throw invalid("Enter a material or select a commodity");
            String unit = line.unit().strip().toUpperCase(Locale.ROOT);
            if ("PER_PALLET".equals(line.priceBasis()) && !"PALLET".equals(unit)) throw invalid("Use the pallet unit for per-pallet pricing");
            List<ProjectInputs.Charge> charges = new ArrayList<>();
            for (var charge : line.charges()==null ? List.<ProjectInputs.Charge>of() : line.charges()) {
                resource(scope,"DRIVER",charge.helperId(),null);
                charges.add(new ProjectInputs.Charge(charge.chargeCode().strip().toUpperCase(Locale.ROOT),
                    clean(charge.description()),charge.quantity(),charge.buyUnitPrice(),charge.sellUnitPrice(),
                    charge.mode(),charge.helperId(),clean(charge.vehicleReference())));
            }
            output.add(new ProjectInputs.Material(id,line.laneId(),line.materialId(),description,clean(line.materialType()),
                clean(line.materialSubtype()),line.priceBasis(),unit,line.quantity(),line.weightTonnes(),line.standardUnitPrice(),
                line.buyUnitPrice(),line.sellUnitPrice(),charges));
        }
        return output;
    }

    private void saveContainers(ProjectStore.Scope scope,UUID projectId,List<ProjectInputs.Container> containers) {
        var current = store.containers(scope,projectId);
        var existing = new LinkedHashMap<UUID,Map<String,Object>>();
        current.forEach(row -> existing.put((UUID)row.get("id"),row));
        var definitions = new LinkedHashMap<UUID,ProjectInputs.Container>();
        var numbers = new HashSet<String>();
        for (var container : containers) {
            var master = container.containerMasterId()==null ? null : store.master(scope,"CONTAINER",container.containerMasterId());
            var number = first(clean(container.containerNumber()),master==null ? null : master.path("code").asText());
            var seal = clean(container.sealNumber());
            Integer size = first(container.sizeFt(),master==null ? null : master.path("details").path("sizeFt").asInt());
            String type = first(clean(container.containerType()),master==null ? null : master.path("details").path("containerType").asText(null));
            if (number==null || seal==null || size==null || size<20 || size>45) {
                throw invalid("Enter the container number, seal number and size");
            }
            number = number.toUpperCase(Locale.ROOT);
            UUID id = container.id()==null ? UUID.randomUUID() : container.id();
            if (!numbers.add(number) || definitions.containsKey(id)) throw invalid("The project manifest contains a duplicate container");
            definitions.put(id,new ProjectInputs.Container(id,container.containerMasterId(),number,seal,size,type,clean(container.commodity())));
        }
        for (var previous : current) {
            UUID id = (UUID)previous.get("id");
            var replacement = definitions.get(id);
            if (replacement!=null && sameContainer(previous,replacement)) continue;
            if (previous.get("assignedJobId")!=null) throw conflict("A container assigned to a job cannot be changed or removed");
            jdbc.update("""
                UPDATE transport_project_containers SET active=false
                WHERE tenant_id=:tenant AND branch_id=:branch AND project_id=:project AND id=:id
                """,scope.params().addValue("project",projectId).addValue("id",id));
        }
        for (var container : definitions.values()) {
            var previous = existing.get(container.id());
            if (previous!=null && sameContainer(previous,container)) continue;
            int saved = jdbc.update("""
                INSERT INTO transport_project_containers(id,tenant_id,branch_id,project_id,container_master_id,container_number,
                    seal_number,size_ft,container_type,commodity,active)
                VALUES (:id,:tenant,:branch,:project,:master,:number,:seal,:size,:type,:commodity,true)
                ON CONFLICT (id) DO UPDATE SET container_master_id=EXCLUDED.container_master_id,container_number=EXCLUDED.container_number,
                    seal_number=EXCLUDED.seal_number,size_ft=EXCLUDED.size_ft,container_type=EXCLUDED.container_type,
                    commodity=EXCLUDED.commodity,active=true
                WHERE (transport_project_containers.tenant_id,transport_project_containers.branch_id,transport_project_containers.project_id)
                    =(EXCLUDED.tenant_id,EXCLUDED.branch_id,EXCLUDED.project_id)
                """,scope.params().addValue("project",projectId).addValue("id",container.id()).addValue("master",container.containerMasterId())
                    .addValue("number",container.containerNumber()).addValue("seal",container.sealNumber()).addValue("size",container.sizeFt())
                    .addValue("type",container.containerType()).addValue("commodity",container.commodity()));
            if (saved!=1) throw conflict("Container does not belong to this project");
        }
    }

    private static boolean sameContainer(Map<String,Object> row,ProjectInputs.Container value) {
        return Objects.equals(row.get("containerMasterId"),value.containerMasterId())
            && Objects.equals(row.get("containerNumber"),value.containerNumber()) && Objects.equals(row.get("sealNumber"),value.sealNumber())
            && Objects.equals(row.get("sizeFt"),value.sizeFt()) && Objects.equals(row.get("containerType"),value.containerType())
            && Objects.equals(row.get("commodity"),value.commodity());
    }

    private void audit(ProjectStore.Scope scope,String event,String entity,UUID id) {
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (:tenant,:actor,:event,:entity,:id,jsonb_build_object('branchId',CAST(:branch AS text)))
            """,scope.params().addValue("event",event).addValue("entity",entity).addValue("id",id.toString()));
    }

    private static void verifyOpen(Map<String,Object> project,Map<String,Object> job) {
        if (CLOSED.contains(project.getOrDefault("status","")) || CLOSED.contains(job.getOrDefault("status",""))) {
            throw conflict("A completed or cancelled project or job cannot be changed");
        }
    }

    private static void requireVersion(Map<String,Object> entity,Integer version) {
        if (!entity.isEmpty() && !Objects.equals(((Number)entity.get("version")).intValue(),version)) {
            throw conflict("This record has changed. Reload it before saving.");
        }
    }

    private static Map<String,Object> snapshot(Object input,String... fields) {
        Map<String,Object> snapshot = JSON.convertValue(input,SNAPSHOT);
        for (String field : fields) snapshot.remove(field);
        return snapshot;
    }

    private static List<ProjectInputs.Material> materials(Map<String,Object> record) {
        return record.get("materials")==null ? List.of() : JSON.convertValue(record.get("materials"),MATERIALS);
    }

    private static ProjectInputs.CostRates costRates(Map<String,Object> record) {
        return record.get("costRates")==null ? NO_COST_RATES : JSON.convertValue(record.get("costRates"),ProjectInputs.CostRates.class);
    }

    private static List<ProjectInputs.CommissionRate> commissions(Map<String,Object> record) {
        return record.get("commissionRates")==null ? List.of() : JSON.convertValue(record.get("commissionRates"),COMMISSIONS);
    }

    private static List<ProjectInputs.CommissionRate> commissionRates(List<ProjectInputs.CommissionRate> rates) {
        Set<String> seen = new HashSet<>();
        for (var rate : rates) {
            if (!seen.add(rate.category())) throw invalid("Configure each commission category once");
            if ("PERCENT_OF_REVENUE".equals(rate.basis()) && rate.rate().compareTo(BigDecimal.valueOf(100))>0) {
                throw invalid("Commission percentages cannot exceed 100");
            }
        }
        return rates;
    }

    private static <T> T first(T requested,T fallback) { return requested==null ? fallback : requested; }
    private static String clean(String value) { return value==null || value.isBlank() ? null : value.strip(); }
    static ResponseStatusException invalid(String detail) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,detail); }
    static ResponseStatusException conflict(String detail) { return new ResponseStatusException(HttpStatus.CONFLICT,detail); }
    static ResponseStatusException missing(String detail) { return new ResponseStatusException(HttpStatus.NOT_FOUND,detail); }
}
