package com.tmsone.platform.projects;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Repository
class ProjectStore {
    static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<LinkedHashMap<String,Object>> MAP = new TypeReference<>() { };
    private static final String PROJECTS = """
        SELECT p.id,p.reference,p.name,p.project_type AS "projectType",p.customer_id AS "customerId",c.name AS "customerName",
            p.contract_id AS "contractId",p.quotation_reference AS "quotationReference",p.status,p.booking_date AS "bookingDate",
            p.start_date AS "startDate",p.end_date AS "endDate",p.version,p.quantity,p.unit,p.weight_tonnes AS "weightTonnes",
            p.container_required AS "containerRequired",p.details::text AS "detailJson",
            COALESCE(NULLIF(p.quantity,0),progress.planned,0) AS "totalQuantity",
            COALESCE(progress.completed,0) AS "completedQuantity",
            GREATEST(COALESCE(NULLIF(p.quantity,0),progress.planned,0)-COALESCE(progress.completed,0),0) AS "remainingQuantity",
            progress.count AS "jobCount"
        FROM transport_projects p
        JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(p.tenant_id,p.branch_id,p.customer_id)
        LEFT JOIN LATERAL (
            SELECT COUNT(*) FILTER (WHERE j.status<>'CANCELLED') AS count,
                SUM((j.totals->'quantityByUnit'->>p.unit)::numeric) FILTER (WHERE j.status<>'CANCELLED') AS planned,
                SUM((j.totals->'quantityByUnit'->>p.unit)::numeric) FILTER (WHERE j.status='COMPLETED') AS completed
            FROM transport_project_jobs j WHERE (j.tenant_id,j.branch_id,j.project_id)=(p.tenant_id,p.branch_id,p.id)
        ) progress ON true
        WHERE p.tenant_id=:tenant AND p.branch_id=:branch
        """;

    private static final String JOBS = """
        SELECT j.id,j.reference,j.version,j.status,p.customer_id AS "customerId",c.name AS "customerName",
            j.project_id AS "projectId",j.order_id AS "orderId",o.reference AS "orderReference",
            o.status AS "orderStatus",j.trip_id AS "tripId",t.reference AS "tripReference",t.status AS "tripStatus",
            j.container_id AS "containerId",m.container_number AS "containerNumber",
            j.delivery_order_reference AS "deliveryOrderReference",j.start_at AS "startAt",j.end_at AS "endAt",
            j.execution_mode AS "executionMode",j.totals::text AS "totalsJson",j.details::text AS "detailJson",
            i.reference AS "invoiceReference",i.status AS "invoiceStatus"
        FROM transport_project_jobs j
        JOIN transport_projects p ON (p.tenant_id,p.branch_id,p.id)=(j.tenant_id,j.branch_id,j.project_id)
        JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(p.tenant_id,p.branch_id,p.customer_id)
        LEFT JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.id)=(j.tenant_id,j.branch_id,j.order_id)
        LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(j.tenant_id,j.branch_id,j.trip_id)
        LEFT JOIN transport_project_containers m ON (m.tenant_id,m.branch_id,m.project_id,m.id)=(j.tenant_id,j.branch_id,j.project_id,j.container_id)
        LEFT JOIN commercial_invoice_orders io ON (io.tenant_id,io.branch_id,io.order_id)=(j.tenant_id,j.branch_id,j.order_id) AND io.active
        LEFT JOIN commercial_invoices i ON (i.tenant_id,i.branch_id,i.id)=(io.tenant_id,io.branch_id,io.invoice_id)
        WHERE j.tenant_id=:tenant AND j.branch_id=:branch AND j.project_id=:project
        """;

    final NamedParameterJdbcTemplate jdbc;

    ProjectStore(JdbcTemplate jdbc) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    record Scope(UUID tenantId, UUID branchId, UUID actorId) {
        MapSqlParameterSource params() {
            return new MapSqlParameterSource().addValue("tenant",tenantId).addValue("branch",branchId).addValue("actor",actorId);
        }
    }

    Map<String,Object> workspace(Scope scope) {
        var result = lookups(scope);
        result.put("projects", rows(PROJECTS+" ORDER BY p.booking_date DESC,p.reference DESC",scope.params()).stream().map(ProjectStore::summary).toList());
        return result;
    }

    Map<String,Object> lookups(Scope scope) {
        var result = one("""
            SELECT trim(t.currency) AS currency,t.money_decimals AS "moneyDecimals",
                (CURRENT_TIMESTAMP AT TIME ZONE b.timezone)::date AS today
            FROM branches b JOIN tenants t ON t.id=b.tenant_id WHERE b.tenant_id=:tenant AND b.id=:branch
            """,scope.params(),"Branch not found");
        result.put("customers",rows("""
            SELECT id,code,name FROM transport_customers WHERE tenant_id=:tenant AND branch_id=:branch AND active ORDER BY code
            """,scope.params()));
        result.put("contracts",rows("""
            SELECT id,code,name,customer_id AS "customerId" FROM commercial_contracts
            WHERE tenant_id=:tenant AND branch_id=:branch ORDER BY code
            """,scope.params()));
        result.put("lanes",lookup(scope,"LANE"));
        result.put("commodities",lookup(scope,"COMMODITY"));
        result.put("containerMasters",lookup(scope,"CONTAINER"));
        result.put("consignees",lookup(scope,"CONSIGNEE"));
        result.put("chargeCodes",lookup(scope,"CHARGE_CODE"));
        result.put("locations",lookup(scope,"LOCATION"));
        result.put("vehicles",resources(scope,"VEHICLE"));
        result.put("trailers",resources(scope,"TRAILER"));
        result.put("drivers",resources(scope,"DRIVER"));
        return result;
    }

    Map<String,Object> project(Scope scope, UUID projectId) {
        return expand(one(PROJECTS+" AND p.id=:project",scope.params().addValue("project",projectId),"Project not found"));
    }

    boolean hasAvailableContainer(Scope scope, UUID projectId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM transport_project_containers m
                WHERE m.tenant_id=:tenant AND m.branch_id=:branch AND m.project_id=:project AND m.active
                  AND NOT EXISTS (SELECT 1 FROM transport_project_jobs j
                      WHERE (j.tenant_id,j.branch_id,j.project_id,j.container_id)=(m.tenant_id,m.branch_id,m.project_id,m.id)
                        AND j.status<>'CANCELLED'))
            """,scope.params().addValue("project",projectId),Boolean.class));
    }

    List<Map<String,Object>> jobs(Scope scope, UUID projectId) {
        return rows(JOBS+" ORDER BY j.start_at DESC,j.reference DESC",scope.params().addValue("project",projectId))
            .stream().map(ProjectStore::summary).toList();
    }

    Map<String,Object> job(Scope scope, UUID projectId, UUID jobId) {
        return expand(one(JOBS+" AND j.id=:job",scope.params().addValue("project",projectId).addValue("job",jobId),"Project job not found"));
    }

    List<Map<String,Object>> containers(Scope scope, UUID projectId) {
        return rows("""
            SELECT m.id,m.container_master_id AS "containerMasterId",m.container_number AS "containerNumber",
                m.seal_number AS "sealNumber",m.size_ft AS "sizeFt",m.container_type AS "containerType",m.commodity,
                j.id AS "assignedJobId",j.reference AS "assignedJobReference"
            FROM transport_project_containers m
            LEFT JOIN transport_project_jobs j ON (j.tenant_id,j.branch_id,j.project_id,j.container_id)=(m.tenant_id,m.branch_id,m.project_id,m.id)
                AND j.status<>'CANCELLED'
            WHERE m.tenant_id=:tenant AND m.branch_id=:branch AND m.project_id=:project AND m.active
            ORDER BY m.container_number
            """,scope.params().addValue("project",projectId));
    }

    void lockBranch(Scope scope) {
        one("SELECT id FROM branches WHERE tenant_id=:tenant AND id=:branch AND active FOR UPDATE",scope.params(),"Branch not found");
    }

    void lockOrders(Scope scope, List<UUID> orderIds) {
        if (!orderIds.isEmpty()) {
            rows("""
                SELECT id FROM transport_orders WHERE tenant_id=:tenant AND branch_id=:branch AND id IN (:ids) ORDER BY id FOR UPDATE
                """,scope.params().addValue("ids",orderIds));
        }
    }

    boolean reserved(Scope scope, UUID order) {
        return order != null && Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM commercial_invoice_orders
                WHERE tenant_id=:tenant AND branch_id=:branch AND order_id=:id AND active)
            """,scope.params().addValue("id",order),Boolean.class));
    }

    int decimals(Scope scope) {
        return jdbc.queryForObject("SELECT money_decimals FROM tenants WHERE id=:tenant",scope.params(),Integer.class);
    }

    Map<String,Object> order(Scope scope, UUID orderId) {
        return one("""
            SELECT id,status,customer_id AS "customerId",quantity,unit,rate,trip_id AS "tripId",
                pickup_location AS "originName",delivery_location AS "destinationName"
            FROM transport_orders WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """,scope.params().addValue("id",orderId),"Order not found in this branch");
    }

    Map<String,Object> trip(Scope scope, UUID orderId, UUID tripId) {
        return one("""
            SELECT t.id,t.status,t.equipment,t.vehicle_id AS "vehicleId",t.trailer_id AS "trailerId",
                t.driver_id AS "driverId",t.helper_id AS "helperId",t.container_id AS "containerId",r.distance_km AS "distanceKm"
            FROM transport_trips t JOIN transport_trip_orders j ON (j.tenant_id,j.branch_id,j.trip_id)=(t.tenant_id,t.branch_id,t.id)
            LEFT JOIN transport_routes r ON (r.tenant_id,r.branch_id,r.trip_id)=(t.tenant_id,t.branch_id,t.id)
            WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.id=:trip AND j.order_id=:order
            """,scope.params().addValue("trip",tripId).addValue("order",orderId),"Trip is not linked to this order");
    }

    JsonNode master(Scope scope, String kind, UUID id) {
        var row = one("""
            SELECT code,name,details::text AS details FROM master_data_records
            WHERE tenant_id=:tenant AND branch_id=:branch AND kind=:kind AND id=:id
            """,scope.params().addValue("kind",kind).addValue("id",id),"Master record not found in this branch");
        var node = JSON.readTree((String)row.get("details")).deepCopy();
        return JSON.createObjectNode().put("code",(String)row.get("code")).put("name",(String)row.get("name")).set("details",node);
    }

    Map<String,Object> one(String sql, MapSqlParameterSource params, String missing) {
        List<Map<String,Object>> found = rows(sql,params);
        if (found.isEmpty()) throw ProjectService.missing(missing);
        return found.getFirst();
    }

    List<Map<String,Object>> rows(String sql,MapSqlParameterSource params) {
        return jdbc.queryForList(sql,params);
    }

    private List<Map<String,Object>> lookup(Scope scope,String kind) {
        return rows("""
            SELECT id,code,name,name_ar AS "nameAr",details::text AS "detailJson"
            FROM master_data_records WHERE tenant_id=:tenant AND branch_id=:branch AND active AND kind=:kind ORDER BY code
            """,scope.params().addValue("kind",kind)).stream().map(row -> {
                row.put("details",JSON.readTree((String)row.remove("detailJson")));
                return row;
            }).toList();
    }

    private List<Map<String,Object>> resources(Scope scope,String kind) {
        return rows("""
            SELECT id,code,name,equipment,ownership FROM transport_resources
            WHERE tenant_id=:tenant AND branch_id=:branch AND kind=:kind ORDER BY code
            """,scope.params().addValue("kind",kind));
    }

    private static Map<String,Object> summary(Map<String,Object> row) {
        return detail(row,false);
    }

    private static Map<String,Object> expand(Map<String,Object> row) {
        return detail(row,true);
    }

    private static Map<String,Object> detail(Map<String,Object> row, boolean full) {
        var result = new LinkedHashMap<String,Object>();
        String details = (String)row.remove("detailJson");
        String totals = (String)row.remove("totalsJson");
        if (full) result.putAll(JSON.readValue(details,MAP));
        result.putAll(row);
        if (totals != null) result.put("totals",JSON.readTree(totals));
        return result;
    }
}
