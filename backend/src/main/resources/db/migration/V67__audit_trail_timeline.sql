CREATE INDEX record_history_audit_timeline_idx
    ON record_history (tenant_id,branch_id,occurred_at DESC,id DESC);

CREATE INDEX iam_record_history_audit_timeline_idx
    ON iam_record_history (tenant_id,occurred_at DESC,id DESC);
