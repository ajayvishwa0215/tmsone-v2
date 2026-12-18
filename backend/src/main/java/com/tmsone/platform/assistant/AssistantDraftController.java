package com.tmsone.platform.assistant;

import static com.tmsone.platform.assistant.AssistantDraftAction.*;

import com.tmsone.platform.iam.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/branches/{branch}/control-tower/assistant/actions")
class AssistantDraftController {
    record Submit(@NotNull Kind kind, @NotNull JsonNode input, @NotNull @Pattern(regexp="[a-f0-9]{64}") String fingerprint,
                  @NotNull UUID requestId) { }
    record Decision(@NotNull Boolean approve) { }

    private final AssistantDrafts drafts;

    AssistantDraftController(AssistantDrafts drafts) {
        this.drafts = drafts;
    }

    @GetMapping
    AssistantDrafts.Register register(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch) {
        return drafts.register(new Context(tenant,branch,user));
    }

    @GetMapping("/{kind}/options")
    Map<String,List<Option>> options(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch,
            @PathVariable Kind kind, @RequestParam(required=false) String reference) {
        return drafts.options(new Context(tenant,branch,user),kind,reference);
    }

    @PostMapping("/{kind}/preview")
    AssistantDrafts.Preview preview(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch,
            @PathVariable Kind kind, @RequestBody JsonNode input) {
        return drafts.preview(new Context(tenant,branch,user),kind,input);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    AssistantDrafts.Proposal submit(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch,
            @Valid @RequestBody Submit input) {
        return drafts.submit(new Context(tenant,branch,user),input);
    }

    @PostMapping("/{id}/decision")
    AssistantDrafts.Proposal decide(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID branch,
            @PathVariable UUID id, @Valid @RequestBody Decision input) {
        return drafts.decide(new Context(tenant,branch,user),id,input.approve());
    }
}
