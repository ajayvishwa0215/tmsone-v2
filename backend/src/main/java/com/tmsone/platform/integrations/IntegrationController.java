package com.tmsone.platform.integrations;

import static com.tmsone.platform.integrations.IntegrationStore.*;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/branches/{branch}/integrations")
class IntegrationController {
    private final TenantAccess access;
    private final IntegrationOperations operations;
    private final GpsPositionIntake gps;
    private final LocalErpSimulator erpSimulator;

    IntegrationController(TenantAccess access,IntegrationOperations operations,GpsPositionIntake gps,LocalErpSimulator erpSimulator) {
        this.access=access;
        this.operations=operations;
        this.gps=gps;
        this.erpSimulator=erpSimulator;
    }

    @GetMapping
    Registry registry(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch) {
        return operations.registry(scope(user,tenant,branch,"view"));
    }

    @PostMapping("/connectors")
    @ResponseStatus(HttpStatus.CREATED)
    ConnectorView create(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
                         @Valid @RequestBody IntegrationInputs.Connector input) {
        return operations.save(scope(user,tenant,branch,"configure"),null,input);
    }

    @PutMapping("/connectors/{id}")
    ConnectorView edit(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,@PathVariable UUID id,
                       @Valid @RequestBody IntegrationInputs.Connector input) {
        return operations.save(scope(user,tenant,branch,"configure"),id,input);
    }

    @PostMapping("/connectors/{id}/actions")
    ConnectorView state(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,@PathVariable UUID id,
                        @Valid @RequestBody IntegrationInputs.Action input) {
        return operations.state(scope(user,tenant,branch,"configure"),id,input);
    }

    @PostMapping("/connectors/{id}/test")
    Receipt test(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,@PathVariable UUID id) {
        return operations.test(scope(user,tenant,branch,"configure"),id);
    }

    @PostMapping("/connectors/{id}/positions")
    GpsPositionIntake.Result positions(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
                                       @PathVariable UUID id,@Valid @RequestBody GpsPositionIntake.Batch input) {
        return gps.accept(scope(user,tenant,branch,"dispatch"),id,input);
    }

    @GetMapping("/events/{id}")
    Event event(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,@PathVariable UUID id) {
        return operations.event(scope(user,tenant,branch,"view"),id);
    }

    @PostMapping("/events/{id}/preview")
    Receipt preview(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,@PathVariable UUID id,
                    @Valid @RequestBody IntegrationInputs.Preview input) {
        return operations.preview(scope(user,tenant,branch,"dispatch"),id,input.connectorId());
    }

    @GetMapping("/deliveries/{id}")
    Receipt delivery(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,@PathVariable UUID id) {
        return operations.delivery(scope(user,tenant,branch,"view"),id);
    }

    @GetMapping("/erp-simulator/invoices")
    List<SimulatorInvoiceOption> simulatorInvoices(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch) {
        var scope=scope(user,tenant,branch,"dispatch");
        access.requireBranchPermission(user,tenant,branch,"finance.view");
        return erpSimulator.drafts(scope);
    }

    @PostMapping("/erp-simulator/deliveries")
    Receipt simulateErpDraft(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
                             @Valid @RequestBody SimulateDraft request) {
        var scope=scope(user,tenant,branch,"dispatch");
        access.requireBranchPermission(user,tenant,branch,"finance.view");
        return erpSimulator.submit(scope,request.invoiceId());
    }

    @PostMapping("/deliveries/{id}/retry")
    Receipt retry(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,@PathVariable UUID id) {
        return operations.retry(scope(user,tenant,branch,"dispatch"),id,
            ()->access.requireBranchPermission(user,tenant,branch,"finance.view"));
    }

    @PostMapping("/deliveries/{id}/simulate-timeout")
    Receipt simulateErpTimeout(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
                               @PathVariable UUID id,@Valid @RequestBody(required=false) SimulateTimeout request) {
        var scope=scope(user,tenant,branch,"dispatch");
        access.requireBranchPermission(user,tenant,branch,"finance.view");
        int timeouts=request==null || request.timeouts()==null ? 1 : request.timeouts();
        return erpSimulator.simulateTimeout(scope,id,timeouts);
    }

    record SimulateDraft(@NotNull UUID invoiceId) { }
    record SimulateTimeout(@Min(1) @Max(ERP_AUTOMATIC_RETRY_LIMIT+1) Integer timeouts) { }

    private Scope scope(CurrentUser user,UUID tenant,UUID branch,String action) {
        access.requireBranchPermission(user,tenant,branch,"integrations.view");
        if(!"view".equals(action))access.requireBranchPermission(user,tenant,branch,"integrations."+action);
        return new Scope(tenant,branch,user.id());
    }
}
