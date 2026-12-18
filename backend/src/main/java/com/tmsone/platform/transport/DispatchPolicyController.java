package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.DispatchPolicyTypes.*;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/branches/{branch}/transport")
class DispatchPolicyController {
    private static final String SETTINGS_VIEW = "settings.view";
    private static final String CONFIGURE = "settings.configure";
    private static final String TRIP_VIEW = "transport.view";
    private static final String DISPATCH = "transport.dispatch";

    private final TenantAccess access;
    private final DispatchPolicyService policies;

    DispatchPolicyController(TenantAccess access,DispatchPolicyService policies) {
        this.access = access;
        this.policies = policies;
    }

    @GetMapping("/dispatch-policies")
    Registry registry(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch) {
        TransportScope scope = scope(user,tenant,branch,SETTINGS_VIEW);
        return policies.registry(scope,access.grantsFor(user,tenant).permissionKeys().contains(TRIP_VIEW));
    }

    @PostMapping("/dispatch-policies")
    @ResponseStatus(HttpStatus.CREATED)
    Policy draft(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
                 @Valid @RequestBody DraftInput input) {
        return policies.draft(scope(user,tenant,branch,CONFIGURE),input);
    }

    @PostMapping("/dispatch-policies/{version}/publish")
    Policy publish(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
                   @PathVariable UUID version) {
        return policies.publish(scope(user,tenant,branch,CONFIGURE),version);
    }

    @GetMapping("/dispatch-policies/{version}/preview/{tripId}")
    Assessment preview(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
                       @PathVariable UUID version,@PathVariable UUID tripId) {
        access.requireBranchPermission(user,tenant,branch,SETTINGS_VIEW);
        return policies.preview(scope(user,tenant,branch,TRIP_VIEW),version,tripId);
    }

    @GetMapping("/trips/{tripId}/dispatch-policy")
    TripReview tripReview(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
                          @PathVariable UUID tripId) {
        return policies.review(scope(user,tenant,branch,TRIP_VIEW),tripId);
    }

    @PostMapping("/trips/{tripId}/dispatch-policy/evidence")
    @ResponseStatus(HttpStatus.CREATED)
    Evidence acceptEvidence(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
                            @PathVariable UUID tripId,@Valid @RequestBody EvidenceInput input) {
        return policies.acceptEvidence(scope(user,tenant,branch,DISPATCH),tripId,input);
    }

    @PostMapping("/trips/{tripId}/dispatch-policy/exception")
    ExceptionApproval approveException(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
                                       @PathVariable UUID tripId,@Valid @RequestBody ExceptionInput input) {
        access.requireBranchPermission(user,tenant,branch,CONFIGURE);
        return policies.approveException(scope(user,tenant,branch,DISPATCH),tripId,input);
    }

    private TransportScope scope(CurrentUser user,UUID tenant,UUID branch,String permission) {
        access.requireBranchPermission(user,tenant,branch,permission);
        return new TransportScope(tenant,branch,user.id());
    }
}
