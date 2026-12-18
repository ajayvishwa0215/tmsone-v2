ALTER TABLE analytics_report_runs
    DROP CONSTRAINT analytics_report_runs_row_count_check,
    ADD CONSTRAINT analytics_run_nonnegative_rows CHECK (row_count >= 0),
    ADD CONSTRAINT analytics_run_branch_key UNIQUE (tenant_id, branch_id, id);

CREATE TABLE analytics_report_run_rows (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    run_id uuid NOT NULL,
    ordinal integer NOT NULL CHECK (ordinal > 0),
    cells text[] NOT NULL,
    PRIMARY KEY (tenant_id, branch_id, run_id, ordinal),
    FOREIGN KEY (tenant_id, branch_id, run_id)
        REFERENCES analytics_report_runs(tenant_id, branch_id, id) ON DELETE CASCADE
);
