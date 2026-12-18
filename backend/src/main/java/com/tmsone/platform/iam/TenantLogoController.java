package com.tmsone.platform.iam;

import com.tmsone.platform.database.DatabaseScope;
import com.tmsone.platform.files.ImageUpload;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branding")
class TenantLogoController {
    private static final int MAX_LOGO_BYTES = 512 * 1024;

    private final JdbcTemplate jdbc;
    private final TenantAccess access;

    TenantLogoController(JdbcTemplate jdbc, TenantAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    @GetMapping
    @Transactional(readOnly = true)
    Branding branding(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId) {
        access.grantsFor(user, tenantId);
        scope(tenantId);
        UUID version = jdbc.query("SELECT version FROM tenant_logos WHERE tenant_id=?",
            rs -> rs.next() ? rs.getObject("version", UUID.class) : null, tenantId);
        return new Branding(version);
    }

    @GetMapping("/logo")
    @Transactional(readOnly = true)
    ResponseEntity<byte[]> logo(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId) {
        access.grantsFor(user, tenantId);
        scope(tenantId);
        var image = jdbc.query("""
            SELECT payload,content_type,filename,pixel_width,pixel_height FROM tenant_logos WHERE tenant_id=?
            """, rs -> rs.next() ? new ImageUpload.Image(rs.getBytes("payload"),rs.getString("content_type"),
                rs.getString("filename"),rs.getInt("pixel_width"),rs.getInt("pixel_height")) : null, tenantId);
        if (image == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"This organisation has no logo");
        return ImageUpload.response(image);
    }

    @PutMapping(path = "/logo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Transactional
    Branding save(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @RequestParam MultipartFile file) {
        configure(user, tenantId);
        var image = ImageUpload.read(file, MAX_LOGO_BYTES);
        UUID version = jdbc.queryForObject("""
            INSERT INTO tenant_logos(tenant_id,filename,content_type,pixel_width,pixel_height,payload)
            VALUES (?,?,?,?,?,?) ON CONFLICT (tenant_id) DO UPDATE
            SET version=gen_random_uuid(),filename=EXCLUDED.filename,content_type=EXCLUDED.content_type,
                pixel_width=EXCLUDED.pixel_width,pixel_height=EXCLUDED.pixel_height,payload=EXCLUDED.payload
            RETURNING version
            """, UUID.class, tenantId, image.filename(),image.contentType(),image.width(),image.height(),image.bytes());
        return new Branding(version);
    }

    @DeleteMapping("/logo")
    @Transactional
    Branding remove(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId) {
        configure(user, tenantId);
        jdbc.update("DELETE FROM tenant_logos WHERE tenant_id=?", tenantId);
        return new Branding(null);
    }

    private void configure(CurrentUser user, UUID tenantId) {
        var grants = access.grantsFor(user, tenantId);
        if (!grants.canManageIam() || !grants.permissionKeys().contains("settings.configure")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Organisation branding requires administrator access");
        }
        scope(tenantId);
        var client = DatabaseScope.auditClient();
        jdbc.queryForList("""
            SELECT set_config('tmsone.actor_id',?,true),set_config('tmsone.audit_browser',?,true),
                set_config('tmsone.audit_platform',?,true)
            """, user.id().toString(),client.browser(),client.platform());
    }

    private void scope(UUID tenantId) {
        jdbc.queryForObject("SELECT set_config('tmsone.tenant_id',?,true)",String.class,tenantId.toString());
    }

    record Branding(UUID logoVersion) {}
}
