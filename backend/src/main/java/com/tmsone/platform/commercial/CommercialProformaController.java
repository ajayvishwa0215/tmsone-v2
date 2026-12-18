package com.tmsone.platform.commercial;

import com.tmsone.platform.iam.CurrentUser;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/branches/{branch}/commercial/billing/proformas")
class CommercialProformaController {
    private final CommercialBillingStore store;
    private final CommercialProformas proformas;

    CommercialProformaController(CommercialBillingStore store, CommercialProformas proformas) {
        this.store = store;
        this.proformas = proformas;
    }

    @GetMapping
    List<Map<String, Object>> list(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenant, @PathVariable UUID branch) {
        return proformas.list(store.scope(actor, tenant, branch, "view"));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    CommercialProformas.Detail create(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenant, @PathVariable UUID branch,
                                      @RequestBody @Valid CommercialProformas.Create input) {
        return proformas.create(store.scope(actor, tenant, branch, "create"), input);
    }

    @GetMapping("/{id}")
    CommercialProformas.Detail detail(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenant,
                                      @PathVariable UUID branch, @PathVariable UUID id) {
        return proformas.detail(store.scope(actor, tenant, branch, "view"), id);
    }

    @PostMapping("/{id}/convert")
    Map<String, Object> convert(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenant,
                                @PathVariable UUID branch, @PathVariable UUID id) {
        return proformas.convert(store.scope(actor, tenant, branch, "create"), id);
    }

    @PostMapping("/{id}/cancel")
    CommercialProformas.Detail cancel(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenant,
                                      @PathVariable UUID branch, @PathVariable UUID id,
                                      @RequestBody @Valid CommercialProformas.Cancel input) {
        return proformas.cancel(store.scope(actor, tenant, branch, "update"), id, input);
    }

    @GetMapping("/{id}/pdf")
    ResponseEntity<byte[]> pdf(@AuthenticationPrincipal CurrentUser actor, @PathVariable UUID tenant,
                               @PathVariable UUID branch, @PathVariable UUID id, @RequestParam(defaultValue="en") String locale,
                               @RequestParam(defaultValue="detail") String layout) {
        return proformas.pdf(store.scope(actor, tenant, branch, "export"), id, "ar".equals(locale), layout);
    }
}
