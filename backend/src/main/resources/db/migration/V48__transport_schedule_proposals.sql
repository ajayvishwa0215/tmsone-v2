CREATE TABLE transport_schedule_proposals (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    inputs jsonb NOT NULL,
    plan jsonb NOT NULL,
    receipt jsonb,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL DEFAULT now() + interval '15 minutes',
    created_by uuid NOT NULL REFERENCES app_users(id),
    applied_at timestamptz,
    applied_by uuid REFERENCES app_users(id),
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id),
    UNIQUE (tenant_id,branch_id,id),
    CHECK ((receipt IS NULL AND applied_at IS NULL AND applied_by IS NULL)
        OR (receipt IS NOT NULL AND applied_at IS NOT NULL AND applied_by IS NOT NULL))
);

CREATE TABLE transport_schedule_subhire_trips (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    proposal_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    PRIMARY KEY (tenant_id,branch_id,trip_id),
    FOREIGN KEY (tenant_id,branch_id,proposal_id) REFERENCES transport_schedule_proposals(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,trip_id) REFERENCES transport_trips(tenant_id,branch_id,id)
);

SELECT tmsone_apply_branch_policies();
