package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.FleetManagementInputs.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@Service
class FleetManagementResources {
    private static final tools.jackson.databind.json.JsonMapper JSON=tools.jackson.databind.json.JsonMapper.builder().build();
    private static final String RESOURCES = """
        SELECT r.id,r.kind,r.code,r.name,r.vehicle_class AS "vehicleClass",r.ownership,r.equipment,
            r.vin,r.configuration,r.capacity_tonnes AS "capacityTonnes",r.capacity_pallets AS "capacityPallets",
            r.in_service_date AS "inServiceDate",r.acquisition_cost AS "acquisitionCost",r.odometer_km AS "odometerKm",
            r.expiry_date AS "expiryDate",r.insurance_expiry AS "insuranceExpiry",r.license_number AS "licenseNumber",
            r.qualification,r.phone,r.email,r.medical_expiry AS "medicalExpiry",r.pay_basis AS "payBasis",
            r.pay_rate AS "payRate",r.emergency_contact AS "emergencyContact",r.fleet_notes AS notes,
            r.fuel_type AS "fuelType",r.cargo_volume_cbm AS "cargoVolumeCbm",r.road_height_m AS "heightM",
            r.road_width_m AS "widthM",r.road_length_m AS "lengthM",r.road_gross_tonnes AS "grossTonnes",
            r.road_axle_tonnes AS "maxAxleTonnes",r.road_axles AS axles,r.tyre_count AS "tyreCount",
            r.inside_length_cm AS "insideLengthCm",r.inside_width_cm AS "insideWidthCm",r.inside_height_cm AS "insideHeightCm",
            r.door_width_cm AS "doorWidthCm",r.door_height_cm AS "doorHeightCm",r.licence_class AS "licenseClass",
            left(r.shift_start::text,5) AS "shiftStart",left(r.shift_end::text,5) AS "shiftEnd",
            r.default_vehicle_id AS "defaultVehicleId",r.registration_profile::text AS "registrationJson",
            coalesce(r.fleet_availability_state,
                CASE r.availability WHEN 'BUSY' THEN 'ON_TRIP' WHEN 'UNAVAILABLE' THEN 'OUT_OF_SERVICE' ELSE r.availability END) AS "manualState",
            CASE ready.readiness_reason
                WHEN 'ACTIVE_TRIP' THEN 'ON_TRIP'
                WHEN 'READY' THEN 'AVAILABLE'
                WHEN 'WORK_ORDER' THEN 'WORKSHOP'
                WHEN 'TYRE' THEN 'INSPECTION_HOLD'
                WHEN 'COMPLIANCE' THEN 'INSPECTION_HOLD'
                WHEN 'EXPIRY' THEN 'INSPECTION_HOLD'
                ELSE coalesce(r.fleet_availability_state,
                    CASE ready.effective_availability WHEN 'BUSY' THEN 'ON_TRIP'
                         WHEN 'UNAVAILABLE' THEN 'OUT_OF_SERVICE' ELSE ready.effective_availability END)
            END AS availability,
            ready.effective_availability AS "effectiveAvailability", ready.readiness_reason AS "readinessReason"
        FROM transport_resources r
        JOIN fleet_resource_readiness ready
           ON (ready.tenant_id,ready.branch_id,ready.resource_id) = (r.tenant_id,r.branch_id,r.id)
        WHERE r.tenant_id=:tenant AND r.branch_id=:branch
        """;
    private static final String TRIPS = """
        SELECT id, reference, status, to_char(planned_dispatch_at, 'YYYY-MM-DD"T"HH24:MI:SS') AS "plannedDispatchAt"
        FROM transport_trips
        WHERE tenant_id=:tenant AND branch_id=:branch AND :id IN (vehicle_id,trailer_id,driver_id,helper_id)
        """;
    private static final String ACTIVE_TRIPS = " AND status IN ('DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED')";

    private final NamedParameterJdbcTemplate jdbc;
    private final com.tmsone.platform.settings.OperatingSettings operating;

    FleetManagementResources(JdbcTemplate template, com.tmsone.platform.settings.OperatingSettings operating) {
        jdbc = new NamedParameterJdbcTemplate(template);
        this.operating = operating;
    }

    Map<String, Object> context(FleetManagementScope scope) {
        Map<String, Object> branch = jdbc.queryForMap("""
            SELECT b.id, b.code,b.name,b.name_ar AS "nameAr",b.timezone,t.currency
            FROM branches b JOIN tenants t ON t.id=b.tenant_id WHERE b.id=:branch AND b.tenant_id=:tenant
            """, scope.parameters());
        branch.put("localDateTime", LocalDateTime.now(ZoneId.of(branch.get("timezone").toString())).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
        branch.put("defaults",operating.defaults(scope.tenantId(),scope.branchId()));
        return branch;
    }

    List<Map<String, Object>> list(FleetManagementScope scope, String kind) {
        MapSqlParameterSource params = scope.parameters();
        String filter = switch (kind == null ? "ALL" : kind.toUpperCase(Locale.ROOT)) {
            case "ALL" -> "";
            case "ASSET" -> " AND r.kind IN ('VEHICLE','TRAILER')";
            case "DRIVER", "VEHICLE", "TRAILER" -> {
                params.addValue("kind", kind.toUpperCase(Locale.ROOT));
                yield " AND r.kind=:kind";
            }
            default -> throw invalid("Choose vehicles, trailers or drivers");
        };
        return jdbc.queryForList(RESOURCES + filter + " ORDER BY r.code", params).stream()
            .map(FleetManagementResources::registration).toList();
    }

    Map<String, Object> detail(FleetManagementScope scope, UUID resourceId) {
        MapSqlParameterSource params = scope.parameters().addValue("id", resourceId);
        return Map.of("resource", resource(scope, resourceId),
            "trips", jdbc.queryForList(TRIPS + " ORDER BY planned_dispatch_at DESC NULLS LAST,created_at DESC LIMIT 100", params),
            "availabilityHistory", jdbc.queryForList("""
                SELECT a.id,a.previous_state AS "previousState",a.new_state AS state,
                    to_char(a.effective_from AT TIME ZONE b.timezone, 'YYYY-MM-DD"T"HH24:MI:SS') AS "effectiveFrom",
                    a.reason,a.related_trip_id AS "relatedTripId",t.reference AS "relatedTripReference",
                    a.related_work_order AS "relatedWorkOrder",a.notes,u.display_name AS "actorName"
                FROM fleet_availability_history a
                JOIN branches b ON b.id=a.branch_id AND b.tenant_id=a.tenant_id
                JOIN app_users u ON u.id=a.actor_user_id
                LEFT JOIN transport_trips t ON t.id=a.related_trip_id AND t.tenant_id=a.tenant_id AND t.branch_id=a.branch_id
                WHERE a.tenant_id=:tenant AND a.branch_id=:branch AND a.resource_id=:id
                ORDER BY a.effective_from DESC,a.created_at DESC LIMIT 150
                """, params));
    }

    Map<String, Object> resource(FleetManagementScope scope, UUID resourceId) {
        return registration(one(RESOURCES + " AND r.id=:id", scope.parameters().addValue("id", resourceId), "Fleet resource"));
    }

    private static Map<String,Object> registration(Map<String,Object> asset) {
        var stored = (String) asset.remove("registrationJson");
        if (stored != null && !"DRIVER".equals(asset.get("kind"))) asset.put("registration",JSON.readTree(stored));
        return asset;
    }

    @Transactional
    public Map<String, Object> saveAsset(FleetManagementScope scope, UUID id, AssetInput input) {
        lockBranch(scope);
        if (input.inServiceDate() != null && input.inServiceDate().isAfter(today(scope))) {
            throw invalid("Purchase or lease date cannot be in the future");
        }
        Map<String, Object> current = id == null ? Map.of() : resource(scope, id);
        if (id != null) {
            if (!input.kind().equals(current.get("kind"))) throw invalid("Vehicle or trailer type cannot be changed after registration");
            if (input.odometerKm() != null && !input.odometerKm().equals(current.get("odometerKm"))) {
                throw invalid("Update the odometer in Fuel → Reconcile odometer");
            }
        }
        Integer previousCount = (Integer) current.get("tyreCount");
        Integer previousAxles = (Integer) current.get("axles");
        Integer count = tyreCount(input.tyreCount(), previousCount);
        Integer axles = input.profile() == null ? previousAxles : input.profile().axles();
        List<String> positions = TyreLayout.positions(input.kind(), count, axles);
        if (id != null && !positions.equals(TyreLayout.positions(input.kind(), previousCount, previousAxles))) {
            verifyFittedPositions(scope, id, positions);
        }
        MapSqlParameterSource p = scope.parameters().addValue("id", id)
            .addValue("kind", input.kind()).addValue("code", code(input.code())).addValue("name", input.name().strip())
            .addValue("vehicleClass", input.vehicleClass()).addValue("ownership", input.ownership())
            .addValue("equipment", input.equipment()).addValue("vin", normalize(input.vin())).addValue("configuration", clean(input.configuration()))
            .addValue("tonnes", input.capacityTonnes()).addValue("pallets", input.capacityPallets()).addValue("date", input.inServiceDate())
            .addValue("cost", input.acquisitionCost()).addValue("odometer", input.odometerKm()).addValue("expiry", input.expiryDate())
            .addValue("insurance", input.insuranceExpiry()).addValue("notes", clean(input.notes()))
            .addValue("tyreCount", count).addValue("axles", axles)
            .addValue("registration", input.registration()==null ? null : JSON.writeValueAsString(input.registration()));
        UUID saved = id;
        try {
            if (id == null) {
                saved = jdbc.queryForObject("""
                    INSERT INTO transport_resources (tenant_id,branch_id,kind,code,name,vehicle_class,ownership,equipment,vin,
                        configuration,capacity_tonnes,capacity_pallets,in_service_date,acquisition_cost,odometer_km,
                        expiry_date,insurance_expiry,fleet_notes,fleet_availability_state,tyre_count,road_axles,registration_profile)
                    VALUES (:tenant,:branch,:kind,:code,:name,:vehicleClass,:ownership,:equipment,:vin,:configuration,
                        :tonnes,:pallets,:date,:cost,:odometer,:expiry,:insurance,:notes,'AVAILABLE',:tyreCount,:axles,
                        coalesce(jsonb_strip_nulls(cast(:registration AS jsonb)),'{}'::jsonb)) RETURNING id
                    """, p, UUID.class);
            } else {
                jdbc.update("""
                    UPDATE transport_resources SET code=:code,name=:name,vehicle_class=:vehicleClass,ownership=:ownership,equipment=:equipment,
                        vin=:vin,configuration=:configuration,capacity_tonnes=:tonnes,capacity_pallets=:pallets,
                        in_service_date=:date,acquisition_cost=:cost,expiry_date=:expiry,insurance_expiry=:insurance,
                        fleet_notes=:notes,tyre_count=:tyreCount,road_axles=:axles,
                        registration_profile=coalesce(jsonb_strip_nulls(cast(:registration AS jsonb)),registration_profile)
                    WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                    """, p);
            }
        } catch (DuplicateKeyException ex) {
            throw conflict("Registration, asset reference or VIN is already registered");
        }
        if (input.profile() != null) saveAssetProfile(scope, saved, input.profile());
        audit(scope, id == null ? "fleet.asset.created" : "fleet.asset.updated", "resource", saved);
        return resource(scope, saved);
    }

    private static Integer tyreCount(JsonNode input, Integer previous) {
        if (input == null || input.isMissingNode()) return previous;
        if (input.isNull()) return null;
        if (!input.isIntegralNumber() || !input.canConvertToInt()) throw invalid("Number of tyres must be a whole number");
        return input.intValue();
    }

    private void verifyFittedPositions(FleetManagementScope scope, UUID id, List<String> positions) {
        List<String> unavailable = jdbc.queryForList("""
            SELECT position FROM fleet_tyre_fitments
            WHERE tenant_id=:tenant AND branch_id=:branch AND vehicle_id=:id AND removed_on IS NULL
              AND position NOT IN (:positions)
            ORDER BY position
            """, scope.parameters().addValue("id", id).addValue("positions", positions), String.class);
        if (!unavailable.isEmpty()) {
            throw conflict("Move or remove the fitted tyres at these positions before changing the layout: " + String.join(", ", unavailable));
        }
    }

    private void saveAssetProfile(FleetManagementScope scope, UUID id, AssetProfile profile) {
        if ((profile.doorWidthCm() != null && profile.insideWidthCm() != null && profile.doorWidthCm() > profile.insideWidthCm())
                || (profile.doorHeightCm() != null && profile.insideHeightCm() != null && profile.doorHeightCm() > profile.insideHeightCm())) {
            throw invalid("Door dimensions cannot exceed the vehicle interior");
        }
        jdbc.update("""
            UPDATE transport_resources SET fuel_type=:fuel,cargo_volume_cbm=:volume,road_height_m=:height,road_width_m=:width,
                road_length_m=:length,road_gross_tonnes=:gross,road_axle_tonnes=:axleWeight,
                inside_length_cm=:insideLength,inside_width_cm=:insideWidth,inside_height_cm=:insideHeight,
                door_width_cm=:doorWidth,door_height_cm=:doorHeight
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, scope.parameters().addValue("id", id).addValue("fuel",profile.fuelType()).addValue("volume",profile.cargoVolumeCbm())
                .addValue("height",profile.heightM()).addValue("width",profile.widthM()).addValue("length",profile.lengthM())
                .addValue("gross",profile.grossTonnes()).addValue("axleWeight",profile.maxAxleTonnes())
                .addValue("insideLength",profile.insideLengthCm()).addValue("insideWidth",profile.insideWidthCm())
                .addValue("insideHeight",profile.insideHeightCm()).addValue("doorWidth",profile.doorWidthCm()).addValue("doorHeight",profile.doorHeightCm()));
    }

    @Transactional
    public Map<String, Object> saveDriver(FleetManagementScope scope, UUID id, DriverInput input) {
        lockBranch(scope);
        if (id != null && !"DRIVER".equals(resource(scope, id).get("kind"))) throw notFound("Driver");
        MapSqlParameterSource p = scope.parameters().addValue("id", id)
            .addValue("code", code(input.code())).addValue("name", input.name().strip())
            .addValue("license", code(input.licenseNumber())).addValue("expiry", input.expiryDate())
            .addValue("qualification", clean(input.qualification())).addValue("phone", clean(input.phone()))
            .addValue("email", clean(input.email())).addValue("medical", input.medicalExpiry()).addValue("basis", input.payBasis())
            .addValue("rate", input.payRate()).addValue("emergency", clean(input.emergencyContact())).addValue("notes", clean(input.notes()));
        UUID saved = id;
        try {
            if (id == null) {
                saved = jdbc.queryForObject("""
                    INSERT INTO transport_resources(tenant_id,branch_id,kind,code,name,license_number,expiry_date,qualification,
                        phone,email,medical_expiry,pay_basis,pay_rate,emergency_contact,fleet_notes,fleet_availability_state)
                    VALUES (:tenant,:branch,'DRIVER',:code,:name,:license,:expiry,:qualification,:phone,:email,:medical,:basis,:rate,
                        :emergency,:notes,'AVAILABLE') RETURNING id
                    """, p, UUID.class);
            } else {
                jdbc.update("""
                    UPDATE transport_resources SET code=:code,name=:name,license_number=:license,expiry_date=:expiry,
                        qualification=:qualification,phone=:phone,email=:email,medical_expiry=:medical,pay_basis=:basis,
                        pay_rate=:rate,emergency_contact=:emergency,fleet_notes=:notes
                    WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id AND kind='DRIVER'
                    """, p);
            }
        } catch (DuplicateKeyException ex) {
            throw conflict("Driver code or licence number is already registered");
        }
        if (input.profile() != null) saveDriverProfile(scope, saved, input.profile());
        audit(scope, id == null ? "fleet.driver.created" : "fleet.driver.updated", "resource", saved);
        return resource(scope, saved);
    }

    private void saveDriverProfile(FleetManagementScope scope, UUID id, DriverProfile profile) {
        if ((profile.shiftStart()==null)!=(profile.shiftEnd()==null)
                || (profile.shiftStart()!=null && profile.shiftStart().withSecond(0).withNano(0).equals(profile.shiftEnd().withSecond(0).withNano(0)))) {
            throw invalid("Enter two different times for the driver's shift");
        }
        if (profile.defaultVehicleId() != null && !"VEHICLE".equals(resource(scope, profile.defaultVehicleId()).get("kind"))) {
            throw invalid("Select a default vehicle in this branch");
        }
        jdbc.update("""
            UPDATE transport_resources SET licence_class=:licenceClass,shift_start=:shiftStart,shift_end=:shiftEnd,default_vehicle_id=:vehicle
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id AND kind='DRIVER'
            """, scope.parameters().addValue("id",id).addValue("licenceClass",profile.licenseClass())
                .addValue("shiftStart",profile.shiftStart()).addValue("shiftEnd",profile.shiftEnd()).addValue("vehicle",profile.defaultVehicleId()));
    }

    @Transactional
    public Map<String, Object> changeAvailability(FleetManagementScope scope, UUID id, AvailabilityInput input) {
        lockBranch(scope);
        Map<String, Object> current = resource(scope, id);
        boolean driver = "DRIVER".equals(current.get("kind"));
        if ((driver && "WORKSHOP".equals(input.state())) || (!driver && "OFF_DUTY".equals(input.state()))) {
            throw invalid("Select a status for this type of resource");
        }
        MapSqlParameterSource p = scope.parameters().addValue("id", id);
        boolean active = !jdbc.queryForList(TRIPS + ACTIVE_TRIPS, p).isEmpty();
        if (active && !"ON_TRIP".equals(input.state())) {
            throw conflict("The resource is assigned to an active trip. Close the trip or report a breakdown in Workshop first.");
        }
        if (input.relatedTripId() != null && jdbc.queryForList(TRIPS + " AND id=:related", p.addValue("related", input.relatedTripId())).isEmpty()) {
            throw invalid("The selected trip is not assigned to this resource");
        }
        if ("ON_TRIP".equals(input.state()) && input.relatedTripId() != null
            && jdbc.queryForList(TRIPS + ACTIVE_TRIPS + " AND id=:related", p).isEmpty()) {
            throw invalid("Select an active trip for the on-trip status");
        }
        OffsetDateTime effective = input.effectiveFrom().atZone(zone(scope)).toOffsetDateTime();
        if (effective.toInstant().isAfter(Instant.now().plusSeconds(5))) throw invalid("Effective time must be now or in the past");
        List<OffsetDateTime> previous = jdbc.query("""
            SELECT effective_from FROM fleet_availability_history WHERE tenant_id=:tenant AND branch_id=:branch AND resource_id=:id
            ORDER BY effective_from DESC, created_at DESC LIMIT 1
            """, p, (rs,row) -> rs.getObject(1, OffsetDateTime.class));
        if (!previous.isEmpty() && effective.isBefore(previous.getFirst())) {
            throw invalid("Effective time must be on or after the most recent availability change");
        }
        String baseState = switch (input.state()) {
            case "AVAILABLE" -> "AVAILABLE";
            case "ON_TRIP" -> active ? "AVAILABLE" : "BUSY";
            case "WORKSHOP" -> "WORKSHOP";
            default -> "UNAVAILABLE";
        };
        p.addValue("state", input.state()).addValue("base", baseState).addValue("previous", current.get("manualState"))
            .addValue("effective", effective).addValue("reason", input.reason()).addValue("related", input.relatedTripId())
            .addValue("workOrder", clean(input.relatedWorkOrder())).addValue("notes", clean(input.notes()));
        jdbc.update("""
            INSERT INTO fleet_availability_history(tenant_id,branch_id,resource_id,previous_state,new_state,effective_from,
                reason,related_trip_id,related_work_order,notes,actor_user_id)
            VALUES (:tenant,:branch,:id,:previous,:state,:effective,:reason,:related,:workOrder,:notes,:actor)
            """, p);
        jdbc.update("""
            UPDATE transport_resources SET availability=:base,fleet_availability_state=:state
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, p);
        audit(scope, "fleet.availability.changed", "resource", id);
        return detail(scope, id);
    }

    void lockBranch(FleetManagementScope scope) {
        one("SELECT id FROM branches WHERE id=:branch AND tenant_id=:tenant AND active FOR UPDATE", scope.parameters(), "Branch");
    }

    ZoneId zone(FleetManagementScope scope) {
        return ZoneId.of(jdbc.queryForObject("SELECT timezone FROM branches WHERE id=:branch AND tenant_id=:tenant", scope.parameters(), String.class));
    }

    LocalDate today(FleetManagementScope scope) {
        return LocalDate.now(zone(scope));
    }

    Map<String, Object> one(String sql, MapSqlParameterSource p, String entity) {
        List<Map<String, Object>> rows = jdbc.queryForList(sql, p);
        if (rows.isEmpty()) throw notFound(entity);
        return rows.getFirst();
    }

    void audit(FleetManagementScope scope, String event, String type, UUID id) {
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (:tenant,:actor,:event,:type,:id, jsonb_build_object('branchId', CAST(:branch AS text)))
            """, scope.parameters().addValue("event", event).addValue("type", type).addValue("id", id.toString()));
    }

    static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static String code(String value) {
        return value.strip().toUpperCase(Locale.ROOT);
    }

    private static String normalize(String value) {
        return clean(value) == null ? null : code(value);
    }

    static ResponseStatusException invalid(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT, message); }
    static ResponseStatusException notFound(String entity) { return new ResponseStatusException(HttpStatus.NOT_FOUND, entity + " not found in this branch"); }
}
