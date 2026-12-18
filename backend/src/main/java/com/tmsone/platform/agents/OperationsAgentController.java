package com.tmsone.platform.agents;

import static com.tmsone.platform.agents.AgentAction.*;
import com.tmsone.platform.iam.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/branches/{branch}/operations-agents")
class OperationsAgentController {
    record Input(@NotNull Kind kind,@NotNull UUID sourceId,@Min(1) @Max(1440) Integer duration,
                 @Size(max=1000) String message,boolean arabic) { }
    record Submit(@NotNull @Valid Input input,@NotNull UUID requestId,@NotNull @Valid Snapshot expected) { }
    record Decide(boolean approve,@NotBlank @Size(max=1000) String reason) { }

    private final OperationsAgents agents;
    OperationsAgentController(OperationsAgents agents) { this.agents=agents; }

    @GetMapping
    OperationsAgents.Register register(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch) {
        return agents.register(new Context(tenant,branch,user));
    }
    @GetMapping("/candidates")
    List<Target> candidates(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,@RequestParam Kind kind) {
        return agents.candidates(new Context(tenant,branch,user),kind);
    }
    @PostMapping("/preview")
    Snapshot preview(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
            @Valid @RequestBody Input input) {
        return agents.preview(new Context(tenant,branch,user),input);
    }
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    OperationsAgents.Proposal submit(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
            @Valid @RequestBody Submit input) {
        return agents.submit(new Context(tenant,branch,user),input);
    }
    @PostMapping("/{id}/decision")
    OperationsAgents.Proposal decide(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,@PathVariable UUID branch,
            @PathVariable UUID id,@Valid @RequestBody Decide input) {
        return agents.decide(new Context(tenant,branch,user),id,input);
    }
}
