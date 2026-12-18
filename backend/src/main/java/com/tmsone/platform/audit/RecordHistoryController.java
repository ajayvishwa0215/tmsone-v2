package com.tmsone.platform.audit;

import com.tmsone.platform.iam.CurrentUser;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/branches/{branch}/history")
class RecordHistoryController {
    private final RecordHistoryAccess access;
    private final RecordHistory history;

    RecordHistoryController(RecordHistoryAccess access,RecordHistory history) {
        this.access=access;
        this.history=history;
    }

    @GetMapping("/{kind}/{id}")
    ResponseEntity<RecordHistory.Page> read(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
            @PathVariable UUID branch,@PathVariable String kind,@PathVariable UUID id,@RequestParam(required=false) String before) {
        var record=access.requireBranch(user,tenant,branch,kind,id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(history.read(tenant,branch,kind,id,record,before));
    }
}
