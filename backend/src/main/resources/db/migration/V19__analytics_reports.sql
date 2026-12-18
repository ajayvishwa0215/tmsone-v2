CREATE TABLE analytics_saved_views (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    owner_id uuid NOT NULL REFERENCES app_users(id),
    name varchar(120) NOT NULL,
    definition jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id),
    UNIQUE (tenant_id,branch_id,owner_id,id)
);
CREATE UNIQUE INDEX analytics_view_name_idx
    ON analytics_saved_views (tenant_id,branch_id,owner_id,lower(name));

CREATE TABLE analytics_report_schedules (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    owner_id uuid NOT NULL REFERENCES app_users(id),
    name varchar(120) NOT NULL,
    definition jsonb NOT NULL,
    cadence varchar(8) NOT NULL CHECK (cadence IN ('DAILY','WEEKLY')),
    weekday smallint NOT NULL CHECK (weekday BETWEEN 1 AND 7),
    run_time time NOT NULL,
    lookback_days smallint NOT NULL CHECK (lookback_days BETWEEN 1 AND 366),
    timezone varchar(80) NOT NULL,
    recipient varchar(254),
    active boolean NOT NULL DEFAULT true,
    next_run_at timestamptz NOT NULL,
    last_run_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id),
    UNIQUE (tenant_id,branch_id,owner_id,id)
);
CREATE INDEX analytics_due_schedule_idx
    ON analytics_report_schedules (next_run_at,id) WHERE active;

CREATE TABLE analytics_report_runs (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    owner_id uuid NOT NULL REFERENCES app_users(id),
    source varchar(80) NOT NULL,
    definition jsonb NOT NULL,
    schedule_id uuid,
    scheduled_for timestamptz,
    status varchar(12) NOT NULL DEFAULT 'QUEUED' CHECK (status IN ('QUEUED','COMPLETE','FAILED')),
    recipient varchar(254),
    delivery_status varchar(20) NOT NULL DEFAULT 'LOCAL' CHECK (delivery_status IN ('LOCAL','PENDING_CONNECTOR')),
    snapshot jsonb,
    row_count integer CHECK (row_count BETWEEN 0 AND 1000),
    truncated boolean NOT NULL DEFAULT false,
    error_text varchar(400),
    created_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id),
    FOREIGN KEY (tenant_id,branch_id,owner_id,schedule_id)
        REFERENCES analytics_report_schedules(tenant_id,branch_id,owner_id,id),
    CHECK ((schedule_id IS NOT NULL) = (scheduled_for IS NOT NULL)),
    UNIQUE (schedule_id,scheduled_for)
);
CREATE INDEX analytics_owner_run_idx
    ON analytics_report_runs (tenant_id,branch_id,owner_id,created_at DESC);
CREATE INDEX analytics_queued_run_idx
    ON analytics_report_runs (created_at,id) WHERE status='QUEUED';
