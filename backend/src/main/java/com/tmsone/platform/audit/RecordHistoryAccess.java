package com.tmsone.platform.audit;

import com.tmsone.platform.analytics.AnalyticsReports;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
class RecordHistoryAccess {
    private final TenantAccess access;
    private final RecordHistory history;
    private final AnalyticsReports reports;

    RecordHistoryAccess(TenantAccess access, RecordHistory history, AnalyticsReports reports) {
        this.access = access;
        this.history = history;
        this.reports = reports;
    }

    RecordHistory.Kind requireBranch(CurrentUser user, UUID tenant, UUID branch, String kind, UUID id) {
        access.requireBranchPermission(user, tenant, branch, "audit.history");
        var record = RecordHistory.kind(kind);
        access.requireBranchPermission(user, tenant, branch, record.permission());
        history.requireInternal(user, tenant, branch);
        requireAdditional(user, tenant, branch, kind, id);
        return record;
    }

    void requireAdditional(CurrentUser user, UUID tenant, UUID branch, String kind, UUID id) {
        if ("DOCUMENT".equals(kind) && history.linkedToInvoice(tenant, branch, id))
            access.requireBranchPermission(user, tenant, branch, "finance.view");
        if (kind.startsWith("INTAKE_"))
            access.requireBranchPermission(user, tenant, branch, "digital.view");
        if (kind.startsWith("AGENT_")) {
            access.requireBranchPermission(user, tenant, branch, "control_tower.view");
            access.requireBranchPermission(user, tenant, branch, "transport.view");
        }
        if ("SCHEDULE_PROPOSAL".equals(kind)) {
            access.requireBranchPermission(user, tenant, branch, "transport.create");
            history.requireScheduleOwner(user, tenant, branch, id);
        }
        if (kind.startsWith("REPORT_"))
            reports.requireRecordHistory(user, tenant, branch, kind, id);
    }
}
