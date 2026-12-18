package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialCostModels.*;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/commercial/costing")
public class CommercialCostController {
    private final TenantAccess access;
    private final CommercialCostService costs;

    public CommercialCostController(TenantAccess access, CommercialCostService costs) {
        this.access = access;
        this.costs = costs;
    }

    @GetMapping("/context")
    public Context context(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        return costs.context(scope(user, tenantId, branchId, "view"));
    }

    @GetMapping("/ledger")
    public List<CostFact> ledger(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID tripId, @RequestParam(required = false) UUID vehicleId) {
        return costs.ledger(scope(user, tenantId, branchId, "view"), from, to, tripId, vehicleId);
    }

    @PostMapping("/actuals")
    @ResponseStatus(HttpStatus.CREATED)
    public ManualActual postActual(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody ActualInput input) {
        return costs.postActual(scope(user, tenantId, branchId, "create"), input);
    }

    @PostMapping("/actuals/{id}/reverse")
    @ResponseStatus(HttpStatus.CREATED)
    public ManualActual reverse(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id, @Valid @RequestBody ReversalInput input) {
        return costs.reverse(scope(user, tenantId, branchId, "reverse"), id, input);
    }

    @PutMapping("/estimates")
    public Estimate saveEstimate(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody EstimateInput input) {
        return costs.saveEstimate(scope(user, tenantId, branchId, "update"), input);
    }

    @GetMapping("/rules")
    public RuleSet rules(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        return costs.rules(scope(user, tenantId, branchId, "view"));
    }

    @PutMapping("/rules")
    public RuleSet saveRules(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody RuleSet input) {
        return costs.saveRules(scope(user, tenantId, branchId, "configure"), input);
    }

    private Scope scope(CurrentUser user, UUID tenantId, UUID branchId, String action) {
        access.requireBranchPermission(user, tenantId, branchId, "finance." + action);
        return costs.scope(tenantId, branchId, user.id());
    }
}
