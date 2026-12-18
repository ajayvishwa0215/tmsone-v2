package com.tmsone.platform.collaboration;

import com.tmsone.platform.iam.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/branches/{branch}/team-chat")
class TeamChatController {
    private final TeamChat chat;

    TeamChatController(TeamChat chat) {
        this.chat = chat;
    }

    @GetMapping
    TeamChat.Inbox inbox(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant) {
        return chat.inbox(tenant, user);
    }

    @GetMapping("/people")
    List<TeamChat.Person> people(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant,
            @RequestParam(defaultValue = "") @Size(max = 120) String query) {
        return chat.people(tenant, user, query.strip());
    }

    @GetMapping("/conversations/{peerId}/messages")
    TeamChat.History history(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant,
            @PathVariable UUID peerId, @RequestParam(required = false) @Positive Long beforeId) {
        return chat.history(tenant, user, peerId, beforeId);
    }

    @PostMapping("/conversations/{peerId}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    TeamChat.Message send(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant,
            @PathVariable UUID peerId, @Valid @RequestBody Send input) {
        return chat.send(tenant, user, peerId, input.content().strip(), input.clientMessageId());
    }

    @PutMapping("/conversations/{peerId}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void read(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID peerId,
            @Valid @RequestBody Read input) {
        chat.markRead(tenant, user, peerId, input.messageId());
    }

    @PutMapping("/conversations/{peerId}/mute")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void mute(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant, @PathVariable UUID peerId,
            @Valid @RequestBody Mute input) {
        chat.mute(tenant, user, peerId, input.muted());
    }

    @PutMapping("/preferences")
    TeamChat.Preferences preferences(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenant,
            @Valid @RequestBody PreferencesChange input) {
        return chat.savePreferences(tenant, user, new TeamChat.Preferences(input.chatPopups(), input.showPreviews()));
    }

    record Send(@NotBlank @Size(max = 4000) String content, UUID clientMessageId) { }
    record Read(@NotNull @Positive Long messageId) { }
    record Mute(@NotNull Boolean muted) { }
    record PreferencesChange(@NotNull Boolean chatPopups, @NotNull Boolean showPreviews) { }
}
