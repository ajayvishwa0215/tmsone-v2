package com.tmsone.platform.system;

import com.tmsone.platform.files.ImageUpload;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/system/branding")
public class PlatformBrandingController {
    private static final int MAX_IMAGE_BYTES = 512 * 1024;
    private final JdbcTemplate jdbc;
    private final TenantAccess access;

    public PlatformBrandingController(JdbcTemplate jdbc, TenantAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    @GetMapping
    public ResponseEntity<Branding> read() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(branding(false));
    }

    @PutMapping
    @Transactional
    public Branding update(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody CopyrightInput input) {
        requireAdmin(user);
        String copyrightText = input.copyrightText().strip();
        Branding previous = branding(true);
        if (!copyrightText.equals(previous.copyrightText())) {
            jdbc.update("UPDATE platform_branding SET copyright_text = ? WHERE singleton", copyrightText);
            jdbc.update("""
                INSERT INTO audit_events (actor_user_id, event_key, entity_type, entity_id, detail)
                VALUES (?, 'settings.platform_copyright.updated', 'platform_branding', 'copyright',
                    jsonb_build_object('before', CAST(? AS text), 'after', CAST(? AS text)))
                """, user.id(), previous.copyrightText(), copyrightText);
        }
        return new Branding(copyrightText, previous.logoVersion(), previous.iconVersion());
    }

    @GetMapping("/logo")
    public ResponseEntity<byte[]> logo() {
        return image(Asset.LOGO);
    }

    @GetMapping("/icon")
    public ResponseEntity<byte[]> icon() {
        return image(Asset.ICON);
    }

    @PutMapping(path = "/logo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Transactional
    public Branding saveLogo(@AuthenticationPrincipal CurrentUser user, @RequestParam("file") MultipartFile file) {
        return saveImage(user, file, Asset.LOGO);
    }

    @DeleteMapping("/logo")
    @Transactional
    public Branding removeLogo(@AuthenticationPrincipal CurrentUser user) {
        return removeImage(user, Asset.LOGO);
    }

    @PutMapping(path = "/icon", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Transactional
    public Branding saveIcon(@AuthenticationPrincipal CurrentUser user, @RequestParam("file") MultipartFile file) {
        return saveImage(user, file, Asset.ICON);
    }

    @DeleteMapping("/icon")
    @Transactional
    public Branding removeIcon(@AuthenticationPrincipal CurrentUser user) {
        return removeImage(user, Asset.ICON);
    }

    private ResponseEntity<byte[]> image(Asset asset) {
        var image = jdbc.query("""
            SELECT %1$s_payload, %1$s_content_type, %1$s_width, %1$s_height
            FROM platform_branding WHERE singleton AND %1$s_version IS NOT NULL
            """.formatted(asset.column), rs -> rs.next() ? new ImageUpload.Image(rs.getBytes(1), rs.getString(2),
                asset.filename, rs.getInt(3), rs.getInt(4)) : null);
        if (image == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No " + asset.label + " has been uploaded");
        }
        return ImageUpload.response(image);
    }

    private Branding saveImage(CurrentUser user, MultipartFile file, Asset asset) {
        requireAdmin(user);
        var image = ImageUpload.read(file, MAX_IMAGE_BYTES);
        if (asset == Asset.ICON && image.width() != image.height()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The app icon must be a square image");
        }
        Branding previous = branding(true);
        UUID version = jdbc.queryForObject("""
            UPDATE platform_branding
            SET %1$s_version = gen_random_uuid(), %1$s_payload = ?, %1$s_content_type = ?, %1$s_width = ?, %1$s_height = ?
            WHERE singleton RETURNING %1$s_version
            """.formatted(asset.column), UUID.class, image.bytes(), image.contentType(), image.width(), image.height());
        UUID before = previous.version(asset);
        auditImage(user, asset, before == null ? "uploaded" : "replaced", before, version);
        return previous.withVersion(asset, version);
    }

    private Branding removeImage(CurrentUser user, Asset asset) {
        requireAdmin(user);
        Branding previous = branding(true);
        UUID before = previous.version(asset);
        if (before != null) {
            jdbc.update("""
                UPDATE platform_branding
                SET %1$s_version = NULL, %1$s_payload = NULL, %1$s_content_type = NULL, %1$s_width = NULL, %1$s_height = NULL
                WHERE singleton
                """.formatted(asset.column));
            auditImage(user, asset, "removed", before, null);
        }
        return previous.withVersion(asset, null);
    }

    private Branding branding(boolean lock) {
        return jdbc.queryForObject("SELECT copyright_text, logo_version, icon_version FROM platform_branding WHERE singleton"
            + (lock ? " FOR UPDATE" : ""), (rs, row) -> new Branding(rs.getString("copyright_text"),
                rs.getObject("logo_version", UUID.class), rs.getObject("icon_version", UUID.class)));
    }

    private void requireAdmin(CurrentUser user) {
        if (!access.isPlatformAdmin(user)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Platform administrator access is required");
        }
    }

    private void auditImage(CurrentUser user, Asset asset, String action, UUID before, UUID after) {
        jdbc.update("""
            INSERT INTO audit_events (actor_user_id, event_key, entity_type, entity_id, detail)
            VALUES (?, ?, 'platform_branding', ?,
                jsonb_build_object('beforeVersion', CAST(? AS uuid), 'afterVersion', CAST(? AS uuid)))
            """, user.id(), "settings.platform_" + asset.column + "." + action, asset.column, before, after);
    }

    private enum Asset {
        LOGO("logo", "product logo", "tmsone-product-logo"),
        ICON("icon", "app icon", "tmsone-app-icon");

        private final String column;
        private final String label;
        private final String filename;

        Asset(String column, String label, String filename) {
            this.column = column;
            this.label = label;
            this.filename = filename;
        }
    }

    public record Branding(String copyrightText, UUID logoVersion, UUID iconVersion) {
        private UUID version(Asset asset) {
            return asset == Asset.LOGO ? logoVersion : iconVersion;
        }

        private Branding withVersion(Asset asset, UUID version) {
            return asset == Asset.LOGO ? new Branding(copyrightText, version, iconVersion)
                : new Branding(copyrightText, logoVersion, version);
        }
    }
    public record CopyrightInput(@NotNull @Size(max = 160) @Pattern(regexp = "[^\\p{Cc}]*") String copyrightText) {}
}
