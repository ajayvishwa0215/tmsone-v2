package com.tmsone.platform.integrations;

import static com.tmsone.platform.integrations.IntegrationInputs.Direction.BIDIRECTIONAL;
import static com.tmsone.platform.integrations.IntegrationInputs.Direction.INBOUND;
import static com.tmsone.platform.integrations.IntegrationInputs.Domain.POSITION;
import static com.tmsone.platform.integrations.IntegrationInputs.Provider.GPS_TELEMATICS;
import static com.tmsone.platform.integrations.IntegrationInputs.Provider.IOT;
import static com.tmsone.platform.integrations.IntegrationInputs.Provider.MOBILE;

import com.tmsone.platform.integrations.IntegrationStore.Scope;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Service
class GpsPositionIntake {
    private static final int MAX_POSITIONS = 100;
    private static final Duration MAX_DELAY = Duration.ofDays(7);
    private static final Duration CLOCK_DRIFT = Duration.ofMinutes(2);
    private final IntegrationStore connectors;
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json;

    GpsPositionIntake(IntegrationStore connectors, NamedParameterJdbcTemplate jdbc, ObjectMapper json) {
        this.connectors = connectors;
        this.jdbc = jdbc;
        this.json = json;
    }

    @Transactional
    Result accept(Scope scope, UUID connectorId, Batch batch) {
        connectors.shareConnector(scope,connectorId);
        var connector = connectors.connector(scope,connectorId);
        if (!"ACTIVE".equals(connector.status()) || (connector.direction()!=INBOUND && connector.direction()!=BIDIRECTIONAL)
                || !Set.of(GPS_TELEMATICS,IOT,MOBILE).contains(connector.provider()) ||
                connector.domains()==null || !connector.domains().contains(POSITION)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Activate an inbound GPS position connector first");
        }

        Set<UUID> vehicles = new HashSet<>();
        List<ResolvedFix> resolved = new ArrayList<>(batch.positions().size());
        Instant now = Instant.now();
        for (Fix fix : batch.positions()) {
            Instant observedAt=validateTime(fix.observedAt(),now);
            Device device=fix.deviceCode()==null ? null : resolveDevice(scope,connectorId,fix.deviceCode(),observedAt);
            UUID vehicle=device==null ? fix.vehicleId() : device.vehicleId();
            if (vehicle==null || (device!=null && fix.vehicleId()!=null && !fix.vehicleId().equals(vehicle))) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Provide a registered vehicle or a device assigned to that vehicle");
            }
            if (!vehicles.add(vehicle)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Submit one fix per vehicle per batch");
            }
            resolved.add(new ResolvedFix(vehicle,device==null ? null : device.id(),fix.observedAt(),
                fix.latitude(),fix.longitude(),fix.speedKph(),fix.headingDegrees()));
        }

        var parameters = new MapSqlParameterSource("tenant",scope.tenant()).addValue("branch",scope.branch())
            .addValue("vehicles",vehicles);
        List<UUID> registered = jdbc.queryForList("""
            SELECT id FROM transport_resources
            WHERE tenant_id=:tenant AND branch_id=:branch AND kind='VEHICLE' AND id IN (:vehicles)
            """,parameters,UUID.class);
        if (registered.size()!=vehicles.size()) {
            throw new ResponseStatusException(HttpStatus.valueOf(422),"Every fix must identify a vehicle in the selected branch");
        }

        parameters.addValue("connector",connector.id()).addValue("positions",json.writeValueAsString(resolved));
        int applied = jdbc.update("""
            INSERT INTO integration_gps_vehicle_positions
                (tenant_id,branch_id,vehicle_id,connector_id,device_id,observed_at,latitude,longitude,speed_kph,heading_degrees)
            SELECT :tenant,:branch,"vehicleId",:connector,"deviceId","observedAt",latitude,longitude,"speedKph","headingDegrees"
            FROM jsonb_to_recordset(CAST(:positions AS jsonb)) AS fix("vehicleId" uuid,"deviceId" uuid,"observedAt" timestamptz,
                latitude numeric,longitude numeric,"speedKph" numeric,"headingDegrees" numeric)
            ORDER BY "vehicleId"
            ON CONFLICT (tenant_id,branch_id,vehicle_id) DO UPDATE SET
                connector_id=excluded.connector_id,device_id=excluded.device_id,observed_at=excluded.observed_at,applied_at=now(),
                latitude=excluded.latitude,longitude=excluded.longitude,speed_kph=excluded.speed_kph,
                heading_degrees=excluded.heading_degrees
            WHERE excluded.observed_at > integration_gps_vehicle_positions.observed_at
            """,parameters);
        return new Result(batch.positions().size(),applied,batch.positions().size()-applied);
    }

    private Device resolveDevice(Scope scope, UUID connectorId, String code, Instant observedAt) {
        var parameters=new MapSqlParameterSource("tenant",scope.tenant()).addValue("branch",scope.branch())
            .addValue("connector",connectorId).addValue("code",code.toUpperCase(Locale.ROOT));
        var devices=jdbc.queryForList("""
            SELECT id FROM master_data_records
            WHERE tenant_id=:tenant AND branch_id=:branch AND kind='GPS_DEVICE' AND code=:code AND active
            FOR SHARE
            """,parameters,UUID.class);
        if (devices.isEmpty()) throw invalidDevice();
        parameters.addValue("device",devices.getFirst());
        var found=jdbc.query("""
            SELECT a.vehicle_id,a.assigned_at FROM (
                SELECT vehicle_id,connector_id,assigned_at FROM integration_gps_device_assignments
                WHERE tenant_id=:tenant AND branch_id=:branch AND device_id=:device
                ORDER BY device_version DESC LIMIT 1
            ) a WHERE a.connector_id=:connector AND a.vehicle_id IS NOT NULL
            """,parameters,(rs,i)->new Device(devices.getFirst(),rs.getObject("vehicle_id",UUID.class),
                rs.getObject("assigned_at",OffsetDateTime.class).toInstant()));
        if (found.isEmpty() || observedAt.isBefore(found.getFirst().assignedAt().truncatedTo(ChronoUnit.SECONDS))) throw invalidDevice();
        return found.getFirst();
    }

    private static ResponseStatusException invalidDevice() {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
            "The fix must come from an active device assigned to this connector at the observation time");
    }

    private static Instant validateTime(String value, Instant now) {
        Instant observedAt;
        try {
            observedAt = OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Enter a valid UTC fix timestamp");
        }
        if (observedAt.isBefore(now.minus(MAX_DELAY)) || observedAt.isAfter(now.plus(CLOCK_DRIFT))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Fix time must be within the last seven days, allowing two minutes of clock drift");
        }
        return observedAt;
    }

    record Batch(@NotNull @Size(min=1,max=MAX_POSITIONS) List<@NotNull @Valid Fix> positions) { }

    record Fix(
        UUID vehicleId,
        @Pattern(regexp="[A-Za-z0-9][A-Za-z0-9_.-]{0,39}") String deviceCode,
        @NotNull @Pattern(regexp="[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\\.[0-9]{1,3})?Z")
        String observedAt,
        @NotNull @Digits(integer=2,fraction=8) @DecimalMin("-90") @DecimalMax("90") BigDecimal latitude,
        @NotNull @Digits(integer=3,fraction=8) @DecimalMin("-180") @DecimalMax("180") BigDecimal longitude,
        @Digits(integer=3,fraction=3) @DecimalMin("0") @DecimalMax("400") BigDecimal speedKph,
        @Digits(integer=3,fraction=3) @DecimalMin("0") @DecimalMax(value="360",inclusive=false) BigDecimal headingDegrees
    ) { }

    private record Device(UUID id,UUID vehicleId,Instant assignedAt) { }
    private record ResolvedFix(UUID vehicleId,UUID deviceId,String observedAt,BigDecimal latitude,BigDecimal longitude,
        BigDecimal speedKph,BigDecimal headingDegrees) { }

    record Result(int received,int applied,int ignored) { }
}
