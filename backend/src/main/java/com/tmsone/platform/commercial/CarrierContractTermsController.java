package com.tmsone.platform.commercial;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.validation.Valid;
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
@RequestMapping("/api/v1/tenants/{tenant}/branches/{branch}/commercial/carrier-contract-terms")
class CarrierContractTermsController {
    private final TenantAccess access;
    private final CarrierContractTerms terms;

    CarrierContractTermsController(TenantAccess access,CarrierContractTerms terms) {
        this.access=access;
        this.terms=terms;
    }

    @GetMapping
    CarrierContractTerms.Workspace workspace(@AuthenticationPrincipal CurrentUser actor,@PathVariable UUID tenant,
                                             @PathVariable UUID branch) {
        access.requireBranchPermission(actor,tenant,branch,"finance.view");
        return terms.workspace(tenant,branch);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    CarrierContractTerms.Term create(@AuthenticationPrincipal CurrentUser actor,@PathVariable UUID tenant,
                                     @PathVariable UUID branch,@Valid @RequestBody CarrierContractTerms.Input input) {
        access.requireBranchPermission(actor,tenant,branch,"finance.create");
        return terms.create(tenant,branch,actor.id(),input);
    }

    @PutMapping("/{id}")
    CarrierContractTerms.Term update(@AuthenticationPrincipal CurrentUser actor,@PathVariable UUID tenant,
                                     @PathVariable UUID branch,@PathVariable UUID id,
                                     @Valid @RequestBody CarrierContractTerms.Input input) {
        access.requireBranchPermission(actor,tenant,branch,"finance.update");
        return terms.update(tenant,branch,actor.id(),id,input);
    }
}
