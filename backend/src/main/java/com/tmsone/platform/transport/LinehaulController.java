package com.tmsone.platform.transport;

import com.tmsone.platform.integrations.GeoModels.Truck;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/branches/{branch}/transport/trips/{trip}/linehaul")
class LinehaulController {
    record Point(@NotNull UUID id, @NotNull @DecimalMin("-90") @DecimalMax("90") Double latitude,
                 @NotNull @DecimalMin("-180") @DecimalMax("180") Double longitude,
                 LocalDateTime opens, LocalDateTime closes, boolean fixed) { }
    record Input(@NotNull LocalDateTime departure, @Min(10) @Max(120) int speed,
                 @DecimalMin("1") @DecimalMax("3") double roadFactor,
                 @Min(15) @Max(1440) int shiftMinutes, @Min(0) @Max(60) int breakMinutes,
                 @Min(1) @Max(14) int occurrences, @Min(1) @Max(14) int intervalDays,
                 @NotNull @Size(min=2,max=9) List<@NotNull @Valid Point> points,@Valid Truck truck) { }
    record Commit(@NotNull @Valid Input input, @NotBlank @Size(max=100) String fingerprint,UUID roadPreviewId) { }

    private final TenantAccess access;
    private final LinehaulPlanning planning;
    LinehaulController(TenantAccess access, LinehaulPlanning planning) {
        this.access=access;
        this.planning=planning;
    }

    @PostMapping("/preview")
    LinehaulPlanning.Result preview(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
            @PathVariable UUID branch,@PathVariable UUID trip,@Valid @RequestBody Input input) {
        access.requireBranchPermission(user,tenant,branch,"transport.view");
        return planning.preview(new TransportScope(tenant,branch,user.id()),trip,input);
    }

    @PostMapping("/apply")
    LinehaulPlanning.Result apply(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
            @PathVariable UUID branch,@PathVariable UUID trip,@Valid @RequestBody Commit input) {
        access.requireBranchPermission(user,tenant,branch,"transport.view");
        access.requireBranchPermission(user,tenant,branch,"transport.update");
        return planning.apply(new TransportScope(tenant,branch,user.id()),trip,input);
    }

    @GetMapping("/road")
    ResponseEntity<LinehaulPlanning.SavedRoad> saved(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
            @PathVariable UUID branch,@PathVariable UUID trip) {
        access.requireBranchPermission(user,tenant,branch,"transport.view");
        var data=planning.saved(new TransportScope(tenant,branch,user.id()),trip);
        return data==null?ResponseEntity.noContent().build():ResponseEntity.ok(data);
    }
}
