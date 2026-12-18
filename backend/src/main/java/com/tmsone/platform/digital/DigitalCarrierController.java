package com.tmsone.platform.digital;

import com.tmsone.platform.iam.CurrentUser;
import jakarta.validation.Valid;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/branches/{branch}/digital/carriers")
class DigitalCarrierController {
    private final DigitalAccess access;
    private final DigitalCarrierStore store;
    private final DigitalCarrierProfiles profiles;
    private final DigitalCarrierTenders tenders;

    DigitalCarrierController(DigitalAccess access, DigitalCarrierStore store,
                             DigitalCarrierProfiles profiles, DigitalCarrierTenders tenders) {
        this.access=access;
        this.store=store;
        this.profiles=profiles;
        this.tenders=tenders;
    }

    @GetMapping
    Map<String,Object> dashboard(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch) {
        return store.dashboard(access.require(user,tenant,branch,"view","CARRIER"));
    }

    @GetMapping("/tenders/{id}")
    Map<String,Object> tender(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch, @PathVariable UUID id) {
        return store.detail(access.require(user,tenant,branch,"view","CARRIER"),id);
    }

    @PostMapping("/profiles")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String,Object> createProfile(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch,
            @Valid @RequestBody DigitalCarrierInputs.Profile input) {
        return profiles.register(access.require(user,tenant,branch,"create",null),input);
    }

    @PutMapping("/profiles/{id}")
    Map<String,Object> updateProfile(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch,
            @PathVariable UUID id, @Valid @RequestBody DigitalCarrierInputs.Profile input) {
        return profiles.save(access.require(user,tenant,branch,"update",null),id,input);
    }

    @PostMapping("/profiles/{id}/actions")
    Map<String,Object> profileAction(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch,
            @PathVariable UUID id, @Valid @RequestBody DigitalCarrierInputs.ProfileAction input) {
        return profiles.status(access.require(user,tenant,branch,"approve",null),id,input);
    }

    @PostMapping("/capacity")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String,Object> createCapacity(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch,
            @Valid @RequestBody DigitalCarrierInputs.Capacity input) {
        return profiles.saveCapacity(access.require(user,tenant,branch,"create","CARRIER"),null,input);
    }

    @PutMapping("/capacity/{id}")
    Map<String,Object> updateCapacity(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch,
            @PathVariable UUID id, @Valid @RequestBody DigitalCarrierInputs.Capacity input) {
        return profiles.saveCapacity(access.require(user,tenant,branch,"update","CARRIER"),id,input);
    }

    @PostMapping("/capacity/{id}/close")
    Map<String,Object> closeCapacity(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch, @PathVariable UUID id) {
        return profiles.closeCapacity(access.require(user,tenant,branch,"update","CARRIER"),id);
    }

    @PostMapping("/tenders")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String,Object> createTender(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch,
            @Valid @RequestBody DigitalCarrierInputs.Tender input) {
        return tenders.save(access.require(user,tenant,branch,"create",null),null,input);
    }

    @PutMapping("/tenders/{id}")
    Map<String,Object> updateTender(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch,
            @PathVariable UUID id, @Valid @RequestBody DigitalCarrierInputs.Tender input) {
        return tenders.save(access.require(user,tenant,branch,"update",null),id,input);
    }

    @PostMapping("/tenders/{id}/invitations")
    Map<String,Object> invite(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch,
            @PathVariable UUID id, @Valid @RequestBody DigitalCarrierInputs.Invitations input) {
        return tenders.invite(access.require(user,tenant,branch,"update",null),id,input);
    }

    @DeleteMapping("/tenders/{id}/invitations/{carrierId}")
    Map<String,Object> uninvite(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch,
            @PathVariable UUID id, @PathVariable UUID carrierId) {
        return tenders.uninvite(access.require(user,tenant,branch,"update",null),id,carrierId);
    }

    @PostMapping("/tenders/{id}/responses")
    Map<String,Object> respond(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch,
            @PathVariable UUID id, @Valid @RequestBody DigitalCarrierInputs.Response input) {
        return tenders.respond(access.require(user,tenant,branch,"update","CARRIER"),id,input);
    }

    @PostMapping("/tenders/{id}/actions")
    Map<String,Object> action(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch,
            @PathVariable UUID id, @Valid @RequestBody DigitalCarrierInputs.TenderAction input) {
        String grant=Set.of("AWARD","REVOKE").contains(input.action()) ? "approve" : "update";
        return tenders.action(access.require(user,tenant,branch,grant,null),id,input);
    }
}
