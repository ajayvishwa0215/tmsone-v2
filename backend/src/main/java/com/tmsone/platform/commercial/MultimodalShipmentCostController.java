package com.tmsone.platform.commercial;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/transport/orders/{orderId}/multimodal/costs")
class MultimodalShipmentCostController {
    private final TenantAccess access;
    private final CommercialCostService ledger;
    private final MultimodalShipmentCosts shipmentCosts;

    MultimodalShipmentCostController(TenantAccess access, CommercialCostService ledger, MultimodalShipmentCosts shipmentCosts) {
        this.access = access;
        this.ledger = ledger;
        this.shipmentCosts = shipmentCosts;
    }

    @GetMapping
    public MultimodalShipmentCosts.Summary get(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID orderId) {
        access.requireBranchPermission(user, tenantId, branchId, "finance.view");
        return shipmentCosts.get(ledger.scope(tenantId, branchId, user.id()), orderId);
    }

    @PutMapping("/main/{kind}")
    public MultimodalShipmentCosts.Summary saveMainCost(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID orderId, @PathVariable MultimodalShipmentCosts.Kind kind,
            @Valid @RequestBody MultimodalShipmentCosts.MainCostInput input) {
        access.requireBranchPermission(user, tenantId, branchId, "finance.view");
        access.requireBranchPermission(user, tenantId, branchId,
            kind == MultimodalShipmentCosts.Kind.ESTIMATE ? "finance.update" : "finance.create");
        return shipmentCosts.saveMainCost(ledger.scope(tenantId, branchId, user.id()), orderId, kind, input);
    }
}
