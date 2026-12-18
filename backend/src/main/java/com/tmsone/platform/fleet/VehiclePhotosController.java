package com.tmsone.platform.fleet;

import com.tmsone.platform.files.ImageUpload;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/fleet/resources/{resourceId}/photos")
class VehiclePhotosController {
    private static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final String VEHICLE = """
        SELECT id FROM transport_resources WHERE tenant_id=:tenant AND branch_id=:branch AND id=:vehicle AND kind IN ('VEHICLE','TRAILER')
        """;
    private static final RowMapper<Photo> PHOTO = (rs, row) -> new Photo(rs.getObject("id", UUID.class),
        rs.getString("filename"), rs.getString("content_type"), rs.getInt("width"), rs.getInt("height"),
        rs.getObject("created_at", OffsetDateTime.class));

    private final NamedParameterJdbcTemplate jdbc;
    private final TenantAccess access;

    VehiclePhotosController(NamedParameterJdbcTemplate jdbc, TenantAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    @GetMapping
    public List<Photo> list(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
                            @PathVariable UUID branchId, @PathVariable UUID resourceId) {
        var params = scope(user, tenantId, branchId, resourceId, "fleet.view");
        checkVehicle(VEHICLE, params);
        return jdbc.query("""
            SELECT id,filename,content_type,width,height,created_at FROM fleet_vehicle_photos
            WHERE tenant_id=:tenant AND branch_id=:branch AND vehicle_id=:vehicle ORDER BY created_at,id
            """, params, PHOTO);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Photo upload(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
                        @PathVariable UUID branchId, @PathVariable UUID resourceId, @RequestParam("file") MultipartFile file) {
        var params = scope(user, tenantId, branchId, resourceId, "fleet.update");
        var image = ImageUpload.read(file, MAX_BYTES);
        checkVehicle(VEHICLE + " FOR UPDATE", params);
        params.addValue("filename", image.filename()).addValue("type", image.contentType())
            .addValue("width", image.width()).addValue("height", image.height()).addValue("payload", image.bytes());
        return jdbc.query("""
            INSERT INTO fleet_vehicle_photos(tenant_id,branch_id,vehicle_id,slot,filename,content_type,width,height,payload)
            SELECT :tenant,:branch,:vehicle,available.slot,:filename,:type,:width,:height,:payload
            FROM generate_series(1,8) AS available(slot)
            WHERE NOT EXISTS (
                SELECT 1 FROM fleet_vehicle_photos p
                WHERE p.tenant_id=:tenant AND p.branch_id=:branch AND p.vehicle_id=:vehicle AND p.slot=available.slot
            )
            ORDER BY available.slot LIMIT 1
            RETURNING id,filename,content_type,width,height,created_at
            """, params, PHOTO).stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                "A vehicle can have up to eight photos"));
    }

    @GetMapping("/{photoId}")
    public ResponseEntity<byte[]> image(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
                                       @PathVariable UUID branchId, @PathVariable UUID resourceId, @PathVariable UUID photoId) {
        var params = scope(user, tenantId, branchId, resourceId, "fleet.view").addValue("photo", photoId);
        var image = jdbc.query("""
            SELECT payload,content_type,filename,width,height FROM fleet_vehicle_photos
            WHERE tenant_id=:tenant AND branch_id=:branch AND vehicle_id=:vehicle AND id=:photo
            """, params, (rs, row) -> new ImageUpload.Image(rs.getBytes("payload"), rs.getString("content_type"),
            rs.getString("filename"), rs.getInt("width"), rs.getInt("height"))).stream().findFirst()
            .orElseThrow(() -> FleetManagementResources.notFound("Vehicle photo"));
        return ImageUpload.response(image);
    }

    @DeleteMapping("/{photoId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void remove(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
                       @PathVariable UUID branchId, @PathVariable UUID resourceId, @PathVariable UUID photoId) {
        var params = scope(user, tenantId, branchId, resourceId, "fleet.update").addValue("photo", photoId);
        checkVehicle(VEHICLE + " FOR UPDATE", params);
        if (jdbc.update("""
            DELETE FROM fleet_vehicle_photos WHERE tenant_id=:tenant AND branch_id=:branch AND vehicle_id=:vehicle AND id=:photo
            """, params) == 0) throw FleetManagementResources.notFound("Vehicle photo");
    }

    private MapSqlParameterSource scope(CurrentUser user, UUID tenant, UUID branch, UUID vehicle, String permission) {
        access.requireBranchPermission(user, tenant, branch, permission);
        return new FleetManagementScope(tenant, branch, user.id()).parameters().addValue("vehicle", vehicle);
    }

    private void checkVehicle(String sql, MapSqlParameterSource params) {
        if (jdbc.query(sql, params, (rs, row) -> rs.getObject("id", UUID.class)).isEmpty()) {
            throw FleetManagementResources.notFound("Vehicle");
        }
    }

    record Photo(UUID id, String filename, String contentType, int width, int height, OffsetDateTime createdAt) {}
}
