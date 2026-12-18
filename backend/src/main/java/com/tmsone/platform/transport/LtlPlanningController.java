package com.tmsone.platform.transport;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/branches/{branch}/transport/ltl")
class LtlPlanningController {
    record Input(@NotNull @Size(min=2,max=20) List<@NotNull UUID> orderIds,
                 @Min(0) @Max(120) int pickupTolerance, @Min(1) @Max(1440) int travelMinutes) { }
    record Commit(@NotNull @Valid Input input,@NotNull UUID requestId,
                  @NotBlank @Pattern(regexp="[a-f0-9]{64}") String fingerprint,@NotNull UUID vehicleId) { }

    private final TenantAccess access;
    private final LtlPlanning planning;
    LtlPlanningController(TenantAccess access,LtlPlanning planning) {
        this.access=access;
        this.planning=planning;
    }

    @PostMapping("/preview")
    LtlPlanning.Preview preview(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
            @Valid @RequestBody Input input) {
        return planning.preview(scope(user,tenant,branch,false),input);
    }

    @PostMapping("/apply")
    Map<String,Object> apply(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
            @Valid @RequestBody Commit input) {
        return planning.apply(scope(user,tenant,branch,true),input);
    }

    @GetMapping("/forecast")
    LtlPlanning.Forecast forecast(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
            @RequestParam(defaultValue="7") int days,@RequestParam(required=false) String origin,
            @RequestParam(required=false) String destination) {
        return planning.forecast(scope(user,tenant,branch,false),days,origin,destination);
    }

    @GetMapping("/forecast/orders")
    List<Map<String,Object>> evidence(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
            @RequestParam String origin,@RequestParam String destination,@RequestParam LocalDate day) {
        return planning.evidence(scope(user,tenant,branch,false),origin,destination,day);
    }

    private TransportScope scope(CurrentUser user,UUID tenant,UUID branch,boolean write) {
        access.requireBranchPermission(user,tenant,branch,"transport.view");
        if (write) access.requireBranchPermission(user,tenant,branch,"transport.create");
        return new TransportScope(tenant,branch,user.id());
    }
}
