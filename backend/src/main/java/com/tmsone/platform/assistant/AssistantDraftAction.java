package com.tmsone.platform.assistant;

import com.tmsone.platform.iam.CurrentUser;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public interface AssistantDraftAction {
    enum Kind { ORDER_DRAFT, LOAD_CONSOLIDATION, ROUTE_PREVIEW, DELAY_MESSAGE }

    record Context(UUID tenantId, UUID branchId, CurrentUser user) { }
    record Option(String id, String reference, String label) { }
    record Review(String reference, Map<String,Object> details) { }
    record Result(String reference, String screen, UUID id) { }

    boolean supports(Kind kind);
    Map<String,List<Option>> options(Context scope, Kind kind, String reference);
    Review preview(Context scope, Kind kind, JsonNode input);
    Result apply(Context scope, Kind kind, JsonNode input, Review review, UUID requestId);
}
